import { useCallback, useRef, useState } from "react";
import { ArrowLeft, ChevronRight, FilePenLine, ListChecks } from "lucide-react";
import { createDenClient, DenApiError, isDenSessionSnapshotCurrent, readDenSettings } from "@/app/lib/den";
import type { DenManagedResourceSnapshot } from "@/app/lib/den-types";
import {
  renderTemplate, usedResource, type ManagedDetail, type ManagedSummary, type TemplateSelection, type UsedResource,
} from "@openwork/types/den/managed-resources";
import { invalidateManagedInventory, readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";

export type ResourceChoice = { kind: "template"; value: TemplateSelection } | { kind: "skill"; value: UsedResource };
type PickerProps = {
  kind: ResourceChoice["kind"];
  snapshot: DenManagedResourceSnapshot;
  refresh: () => Promise<void>;
  disabled: boolean;
  current?: TemplateSelection;
  previous?: TemplateSelection;
  supplement: string;
  merge: boolean;
  apply: (choice: ResourceChoice) => void;
};

/** 变量仅存在于本轮表单。改动任一项都要重新预览，不能提交上次渲染的结果。 */
function TemplateForm({ detail, current, supplement, merge, apply, back }: Pick<PickerProps, "current" | "supplement" | "merge" | "apply"> & {
  detail: Extract<ManagedDetail, { kind: "template" }>;
  back: () => void;
}) {
  const [values, setValues] = useState(() => Object.fromEntries(detail.variables.map(v =>
    [v.key, current?.id === detail.id ? current.values[v.key] : v.defaultValue ?? ""])));
  const [preview, setPreview] = useState<ReturnType<typeof renderTemplate>>();
  const [error, setError] = useState("");
  const [edited, setEdited] = useState(false);
  const [discard, setDiscard] = useState(false);

  /** 编辑时立即清除不再匹配的预览。 */
  function change(key: string, value: string) {
    setValues(previous => ({ ...previous, [key]: value }));
    setEdited(true);
    setPreview(undefined);
    setError("");
  }

  /** 浏览器的日期控件有格式差异，交给共享校验器统一验证。 */
  function previewValues() {
    try {
      setPreview(renderTemplate(detail, values));
      setError("");
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "请检查输入内容。");
    }
  }

  if (discard) return <div role="alert" className="space-y-3">
    <p>切换模板会清空本次填写的内容。</p>
    <div className="flex flex-wrap gap-2">
      <Button variant="outline" onClick={() => setDiscard(false)}>继续填写</Button>
      <Button onClick={back}>放弃并切换</Button>
    </div>
  </div>;

  return <>
    <div className="grid min-w-0 gap-3 sm:grid-cols-2">
      {detail.variables.map(v => <label key={v.key} className="grid min-w-0 gap-1.5 text-sm">
        <span>{v.label}{v.required && <span className="text-destructive"> *</span>}</span>
        {v.type === "select"
          ? <Select value={values[v.key] || null} onValueChange={value => change(v.key, value ?? "")}>
              <SelectTrigger aria-label={v.label} aria-required={v.required} className="w-full min-w-0 rounded-lg">
                <SelectValue placeholder="请选择" />
              </SelectTrigger>
              <SelectContent>
                {!v.required && <SelectItem value="">不填写</SelectItem>}
                {v.options?.map(option => <SelectItem key={option} value={option}>{option}</SelectItem>)}
              </SelectContent>
            </Select>
          : <Input aria-label={v.label} type={v.type} required={v.required} autoComplete="off"
              value={values[v.key]} onChange={event => change(v.key, event.target.value)} />}
      </label>)}
    </div>
    {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
    {preview && <section aria-label="发送预览" className="grid gap-1.5 rounded-lg bg-muted p-3">
      <strong>发送预览</strong>
      <p className="whitespace-pre-wrap">{preview.preview}</p>
      {supplement.trim() && <p className="whitespace-pre-wrap">补充说明　{supplement.trim()}</p>}
    </section>}
    <div className="flex flex-wrap items-center gap-2">
      <Button size="sm" variant="ghost" onClick={() => edited ? setDiscard(true) : back()}><ArrowLeft />切换模板</Button>
      {preview
        ? <Button className="ms-auto" onClick={() => apply({ kind: "template", value: { ...usedResource.parse(detail), ...preview } })}>
            {merge ? "合并草稿并使用模板" : "使用模板"}
          </Button>
        : <Button className="ms-auto" onClick={previewValues}>校验并预览</Button>}
    </div>
  </>;
}

/** 只读企业授权清单，不读取个人技能，不在设备解包或执行任何步骤。 */
export function ManagedResourcePicker({ kind, snapshot, refresh, disabled, current, previous, supplement, merge, apply }: PickerProps) {
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState(false);
  const [pending, setPending] = useState(false);
  const [detail, setDetail] = useState<ManagedDetail>();
  const [error, setError] = useState("");
  const request = useRef<AbortController | undefined>(undefined);
  const isTemplate = kind === "template";
  const label = isTemplate ? "模板" : "技能";
  const items = isTemplate ? snapshot.resources.prompts.filter(p => p.kind === "template") : snapshot.resources.skills;
  // 触发器与选择器一起卸载。弹窗内容在严格模式下会重挂，不能用它的 ref 清理正在核验的请求。
  const cancelOnUnmount = useCallback(() => () => request.current?.abort(), []);

  /** 打开时强制核验当前组织和修订，身份变化不得显示迟到的详情。 */
  async function load(item?: ManagedSummary, resume = false) {
    request.current?.abort();
    const active = new AbortController();
    request.current = active;
    const settings = readDenSettings();
    const valid = () => !active.signal.aborted && isDenSessionSnapshotCurrent(settings)
      && readManagedInventory().snapshot === snapshot;
    setPending(true);
    setDetail(undefined);
    setError("");
    try {
      if (!item || resume) await refresh();
      if (!item) return;
      if (!valid()) return;
      const api = createDenClient({ ...settings, token: settings.authToken });
      const data = await api.getManagedResource(snapshot.organizationId, item, active.signal);
      if (valid()) setDetail(data);
    } catch (e) {
      if (!valid()) return;
      if (e instanceof DenApiError && [401, 403, 404, 409, 426].includes(e.status)) {
        invalidateManagedInventory(e.status === 426 ? "incompatible" : "checking");
        if (e.status !== 426) void refresh();
        return;
      }
      setError(`${label}加载失败，请重新选择或联系管理员。`);
    } finally {
      if (valid()) setPending(false);
    }
  }

  /** 只从当前授权清单重新加载相同版本，不自动带上上一轮的技能或资料。 */
  function editPrevious() {
    if (!previous) return;
    const item = items.find(row => row.id === previous.id && row.revision === previous.revision);
    if (!item) return;
    setOpen(true);
    setEditing(true);
    void load(item, true);
  }

  /** 关闭即销毁未应用的表单和详情，恢复焦点交给工作区对话框。 */
  function toggle(next: boolean) {
    setOpen(next);
    setEditing(false);
    if (next) void load();
    else {
      request.current?.abort();
      setDetail(undefined);
      setError("");
    }
  }

  /** 仅将当前版本的选择放进本会话草稿。 */
  function choose(choice: ResourceChoice) {
    if (!disabled && readManagedInventory().snapshot === snapshot) apply(choice);
    toggle(false);
  }

  return <Dialog open={open} onOpenChange={toggle}>
    <DialogTrigger ref={cancelOnUnmount} render={<Button variant="ghost" size="sm" className="px-1 text-muted-foreground" disabled={disabled} />}>
      {isTemplate ? <FilePenLine /> : <ListChecks />}{label}
    </DialogTrigger>
    {previous && <Button size="sm" variant="ghost" disabled={disabled} onClick={editPrevious}>修改信息</Button>}
    <DialogContent className="max-h-[85dvh] grid-cols-[minmax(0,1fr)] gap-4 overflow-y-auto p-5 [overflow-wrap:anywhere] lg:max-w-lg">
      <DialogTitle className="pe-8">{detail ? `${detail.name} · v${detail.version}` : `企业可用${label}`}</DialogTitle>
      {pending ? <div role="status" aria-label="正在核验企业资源" className="grid gap-3">
        <Skeleton className="h-9 w-full" /><Skeleton className="h-9 w-3/4" />
      </div> : detail ? <>
        <div className="grid gap-1 text-sm text-muted-foreground">
          <p>{detail.description}</p>
          {detail.example && <p className="whitespace-pre-wrap">示例　{detail.example}</p>}
        </div>
        {detail.kind === "template"
          ? <TemplateForm detail={detail} current={editing ? previous : current} supplement={supplement} merge={merge} apply={choose}
              back={() => { setEditing(false); setDetail(undefined); }} />
          : <>
              <ol className="grid list-decimal gap-2 ps-5">{detail.steps.map((step, index) =>
                <li key={index} className="whitespace-pre-wrap">{step}</li>)}</ol>
              <div className="flex flex-wrap items-center gap-2">
                <Button variant="ghost" size="sm" onClick={() => setDetail(undefined)}><ArrowLeft />切换技能</Button>
                <Button className="ms-auto" onClick={() => choose({ kind: "skill", value: usedResource.parse(detail) })}>
                  {merge ? "合并草稿并选用技能" : "选用技能"}
                </Button>
              </div>
            </>}
      </> : <div className="grid min-w-0 divide-y divide-border">
        {error && <p role="alert" className="pb-3 text-sm text-destructive">{error}</p>}
        {!items.length && <p className="text-sm text-muted-foreground">暂无可用{label}，如需使用请联系企业管理员分配。</p>}
        {items.map(item => <button type="button" key={item.id} className="flex min-w-0 items-center gap-3 py-3 text-start hover:text-primary"
          aria-label={item.name} onClick={() => void load(item)}>
          <span className="grid min-w-0 flex-1 gap-1">
            <span className="font-medium">{item.name}{current?.id === item.id && "（修改信息）"}</span>
            <span className="line-clamp-2 text-xs text-muted-foreground">{item.description}</span>
          </span>
          <span className="max-w-24 truncate text-xs text-muted-foreground">v{item.version}</span><ChevronRight className="size-4" />
        </button>)}
      </div>}
    </DialogContent>
  </Dialog>;
}
