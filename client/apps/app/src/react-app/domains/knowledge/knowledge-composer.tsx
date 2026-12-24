/** @jsxImportSource react */
import { createContext, useContext, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { BookOpen, ChevronDown, X } from "lucide-react";
import { readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { readDenSettings } from "@/app/lib/den";
import type { useManagedInventory } from "../cloud/use-managed-inventory";
import { useComposerStateStore } from "../session/surface/composer-state-store";
import { TextComposer } from "../session/surface/composer/text-composer";
import { KnowledgeBaseView } from "./knowledge-base-view";
import { knowledgeOwner, mergeQuestion, safeDraft, type KnowledgeSelection } from "./knowledge-selection";
import { createKnowledgeRoom, hasKnowledgeReference, RoomContext, useKnowledgeRoom } from "./knowledge-room";

type Workspace = ReturnType<typeof useManagedInventory> & {
  user: string;
  org: string;
  workspace: string;
  session: string | null;
  draftOwner?: string | null;
  createSession: () => Promise<string | null>;
};
const KnowledgeWorkspace = createContext<Workspace | null>(null);

/** 只给当前主对话创建短期问答上下文。 */
export function KnowledgeProvider({ value, children }: { value: Workspace | null; children: ReactNode }) {
  const room = useMemo(() => value?.session && value.inventory.snapshot?.organizationId === value.org
    ? createKnowledgeRoom({ user: value.user, org: value.org, workspace: value.workspace, session: value.session }, value.refresh) : null,
  [value?.user, value?.org, value?.workspace, value?.session, value?.inventory.snapshot, value?.refresh]);
  useLayoutEffect(() => () => {
    useComposerStateStore.setState({ knowledgeDrafts: {} });
  }, [value?.user, value?.org]);
  useLayoutEffect(() => {
    const store = useComposerStateStore.getState();
    const snapshot = value?.inventory.snapshot;
    if (value?.inventory.status === "signed_out" || value?.inventory.status === "denied") {
      useComposerStateStore.setState({ knowledgeDrafts: {} });
      return;
    }
    for (const [owner, draft] of Object.entries(store.knowledgeDrafts)) {
      const next = safeDraft(draft, snapshot?.revision);
      if (draft !== next) store.setKnowledgeDraft(owner, next);
    }
  }, [value?.inventory.status, value?.inventory.snapshot]);
  useLayoutEffect(() => room?.connect(), [room]);
  return <KnowledgeWorkspace.Provider value={value}><RoomContext.Provider value={room}>
    {children}
  </RoomContext.Provider></KnowledgeWorkspace.Provider>;
}

/** 目录与输入区只提交待确认选择，不代用户发送。 */
export function bringKnowledge(work: Workspace, selection: KnowledgeSelection, label: string) {
  const owner = knowledgeOwner(work.user, work.org, work.workspace, work.session || work.draftOwner);
  const snapshot = work.inventory.snapshot;
  if (!owner || !snapshot || snapshot.organizationId !== work.org) return false;
  const store = useComposerStateStore.getState();
  store.setKnowledgeDraft(owner, {
    ...(store.knowledgeDrafts[owner] ?? { text: "" }),
    pending: { ...selection, label, revision: snapshot.revision, context: crypto.randomUUID() },
  });
  return true;
}

/** 两个入口共用目录和原文预览。原生模态层负责键盘焦点和 Esc。 */
function Picker({ work, close }: { work: Workspace; close: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  useLayoutEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    void work.refresh();
    return () => dialog.close();
  }, [work.refresh]);
  function choose(selection: KnowledgeSelection, label: string) {
    if (bringKnowledge(work, selection, label)) close();
  }
  return <dialog ref={ref} aria-label="选择知识范围" onCancel={close}
    className="m-auto h-[min(660px,90dvh)] w-[min(680px,95vw)] max-w-full rounded-lg border border-border bg-background text-foreground shadow-xl backdrop:bg-black/20">
    <div className="flex h-full flex-col">
      <div className="flex items-center justify-between gap-2 border-b border-border px-4 py-3">
        <strong className="text-sm">知识范围</strong>
        <button type="button" disabled={!work.inventory.snapshot?.resources.knowledgeBases.length}
          className="ml-auto text-sm text-blue-600 disabled:opacity-50"
          onClick={() => choose({ scope: { mode: "allAuthorized" }, draftText: "" }, "全部授权库")}>使用全部授权库</button>
        <button type="button" aria-label="关闭选择" onClick={close}><X className="size-4" /></button>
      </div>
      <KnowledgeBaseView inventory={work.inventory} refresh={work.refresh} onAskInMainChat={choose} />
    </div>
  </dialog>;
}

type SlotProps = {
  workspace?: string | null; session?: string; draftOwner?: string; draft: string;
  change: (value: string) => void; unsupported: boolean; blocked: boolean;
  children: (accessory?: ReactNode, confirming?: boolean) => ReactNode;
};

/** 仅主工作区的原输入框可接收选择；分屏、远程任务和侧边助手不继承。 */
export function KnowledgeComposer(props: SlotProps) {
  const work = useContext(KnowledgeWorkspace);
  const owner = work && work.workspace === props.workspace && (work.session
    ? work.session === props.session : !props.session && !!work.draftOwner && work.draftOwner === props.draftOwner)
    ? knowledgeOwner(work.user, work.org, work.workspace, work.session || work.draftOwner) : null;
  if (!work || !owner) return props.children();
  return <ScopedComposer key={owner} {...props} owner={owner} work={work} />;
}

/** 选中资料后仍用工作区原有 Lexical 编辑器和 ComposerFrame，隔离个人引擎的工具、历史与附件。 */
function ScopedComposer({ owner, work, ...props }: SlotProps & { owner: string; work: Workspace }) {
  const [picker, setPicker] = useState(false);
  const [templateOpen, setTemplateOpen] = useState(false);
  const [skillOpen, setSkillOpen] = useState(false);
  const [orgPrompts, setOrgPrompts] = useState<Array<Record<string, any>>>([]);
  const [orgSkills, setOrgSkills] = useState<Array<Record<string, any>>>([]);
  const [activeTemplate, setActiveTemplate] = useState<Record<string, any> | null>(null);
  const [templateVars, setTemplateVars] = useState<Record<string, string>>({});
  const [templatePreview, setTemplatePreview] = useState<string>("");
  const [templateError, setTemplateError] = useState<string>("");
  const [selectedTemplateId, setSelectedTemplateId] = useState<string | undefined>(undefined);
  const [selectedSkill, setSelectedSkill] = useState<Record<string, any> | null>(null);
  const { room, turns, busy, stopping, queue, picking, history, cursor } = useKnowledgeRoom();
  useLayoutEffect(() => {
    if (!room || !picking) return;
    room.state.setState({ picking: false });
    setPicker(true);
  }, [room, picking]);
  const last = turns.at(-1);
  const [creating, setCreating] = useState(false);
  const [notice, setNotice] = useState("");
  const [regenerate, setRegenerate] = useState<string>();
  const draft = useComposerStateStore(s => s.knowledgeDrafts[owner]);
  const update = useComposerStateStore(s => s.setKnowledgeDraft);
  const root = useRef<HTMLDivElement>(null);
  const snapshot = work.inventory.snapshot;
  const pending = draft?.pending;
  const selected = draft?.selected;
  const available = snapshot && snapshot.organizationId === work.org;
  const valid = available && selected?.revision === snapshot.revision;
  const original = draft?.text || props.draft;
  const incompatible = props.unsupported || props.blocked || creating;
  const stale = pending && (!available || pending.revision !== snapshot.revision);
  const confirm = pending && (original || incompatible || stale || busy);
  const uncertain = !busy && turns.find(t => t.phase === "unknown" || t.phase === "accepted");
  const disabled = !!(incompatible || !valid || pending || history === "loading" || uncertain || stopping || queue.length >= 3 || (draft?.text.length ?? 0) > 6000);

  /** 首次只建空壳；由实际会话的编辑器核验并领取一次性交接。 */
  async function submit() {
    if (disabled || !draft?.text.trim() || !selected || useComposerStateStore.getState().knowledgeDrafts[owner] !== draft) return;
    const id = crypto.randomUUID();
    setNotice("");
    if (room) {
      if (room.enqueue(id, draft.text, selected, { templateId: selectedTemplateId, skillId: selectedSkill?.id })) {
        update(owner, { selected, text: "" });
        setSelectedTemplateId(undefined);
      } else setNotice("当前无法发送，请重新核验资料。");
      return;
    }
    if (work.session) return;
    const held = { ...draft, submitted: id };
    update(owner, held);
    setCreating(true);
    try {
      const session = await work.createSession();
      const target = knowledgeOwner(work.user, work.org, work.workspace, session);
      const drafts = useComposerStateStore.getState().knowledgeDrafts;
      if (drafts[owner] !== held) return;
      if (!target || drafts[target] || readManagedInventory().snapshot !== snapshot) {
        update(owner, draft);
        setNotice("会话或资料已变化，请核验后再发送。");
        return;
      }
      update(target, held);
      update(owner);
    } catch {
      if (useComposerStateStore.getState().knowledgeDrafts[owner] === held) update(owner, draft);
      setNotice("会话创建失败，请重试。");
    } finally { setCreating(false); }
  }
  useLayoutEffect(() => {
    if (!room || !draft?.submitted || !selected || disabled || useComposerStateStore.getState().knowledgeDrafts[owner] !== draft) return;
    const sent = room.enqueue(draft.submitted, draft.text, selected, { templateId: selectedTemplateId, skillId: selectedSkill?.id });
    update(owner, { text: sent ? "" : draft.text, selected });
    if (sent) setSelectedTemplateId(undefined);
    if (!sent) setNotice("未提交，请重新核验资料。");
  }, [room, draft, selected, disabled, owner, update]);
  function apply() {
    if (!pending || !available || pending.revision !== snapshot.revision || incompatible) return;
    if (props.draft && !draft.text) props.change("");
    update(owner, { selected: pending, text: mergeQuestion(original, pending.draftText) });
  }
  useLayoutEffect(() => {
    if (pending && !confirm) apply();
  }, [pending, confirm, snapshot]);
  useLayoutEffect(() => {
    if (!picker && !pending) root.current?.querySelector<HTMLElement>('[contenteditable="true"]')?.focus();
  }, [selected, picker, pending]);
  async function openTemplateDialog() {
    setTemplateOpen(true);
    setActiveTemplate(null);
    setTemplatePreview("");
    setTemplateError("");
    const s = readDenSettings();
    const base = (s.apiBaseUrl || s.baseUrl || "").replace(/\/+$/, "");
    if (!base || !s.authToken) return;
    try {
      const resp = await fetch(`${base}/v1/me/prompts`, { headers: { Authorization: `Bearer ${s.authToken}` } });
      if (resp.ok) {
        const data = (await resp.json()) as { prompts?: Array<Record<string, any>> };
        setOrgPrompts((data.prompts || []).filter(p => p.promptMode === "template"));
      }
    } catch { setOrgPrompts([]); }
  }

  async function openSkillDialog() {
    setSkillOpen(true);
    const s = readDenSettings();
    const base = (s.apiBaseUrl || s.baseUrl || "").replace(/\/+$/, "");
    if (!base || !s.authToken) return;
    try {
      const resp = await fetch(`${base}/v1/me/skills`, { headers: { Authorization: `Bearer ${s.authToken}` } });
      if (resp.ok) {
        const data = (await resp.json()) as { skills?: Array<Record<string, any>> };
        setOrgSkills(data.skills || []);
      }
    } catch { setOrgSkills([]); }
  }

  async function previewSelectedTemplate() {
    if (!activeTemplate) return;
    setTemplateError("");
    const s = readDenSettings();
    const base = (s.apiBaseUrl || s.baseUrl || "").replace(/\/+$/, "");
    if (!base || !s.authToken) return;
    try {
      const resp = await fetch(`${base}/v1/me/prompts/${activeTemplate.id}/render`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${s.authToken}` },
        body: JSON.stringify({ variables: templateVars }),
      });
      const data = await resp.json();
      if (!resp.ok) {
        setTemplateError(data?.message || "变量校验未通过");
        setTemplatePreview("");
        return;
      }
      setTemplatePreview(data.renderedContent || "");
    } catch {
      setTemplateError("预览失败，请检查网络连接");
    }
  }

  function applyTemplateToComposer() {
    if (!templatePreview.trim() || !activeTemplate) return;
    setSelectedTemplateId(activeTemplate.id);
    if (selected) {
      update(owner, { selected, text: templatePreview });
    } else {
      props.change(templatePreview);
    }
    setTemplateOpen(false);
  }

  const linked = !!work.session && hasKnowledgeReference({ ...work, session: work.session });
  if (!available && !draft && !picker && !linked) return props.children();
  const accessory = <div className="flex min-w-0 flex-wrap items-center gap-2 px-4 pt-3 text-sm">
    {!available && !picker && <KnowledgeBaseView inventory={work.inventory} refresh={work.refresh} />}
    {history === "loading" && <span role="status" className="text-xs text-muted-foreground">正在核验企业记录…</span>}
    {room && history !== "loading" && (cursor || history === "failed") &&
      <button type="button" className="text-xs text-blue-600 hover:underline" disabled={!!busy} onClick={() => room.history(cursor)}>
        {history === "failed" ? "企业记录加载失败，重试" : "加载更早的企业记录"}
      </button>}
    <button type="button" disabled={!!busy || creating || !available} className="inline-flex items-center gap-1 text-blue-600 hover:underline dark:text-blue-400 disabled:opacity-50"
      onClick={() => setPicker(true)}><BookOpen className="size-4" />知识范围<ChevronDown className="size-3" /></button>
    <button type="button" disabled={!!busy || creating || !available} className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground disabled:opacity-50"
      onClick={() => void openTemplateDialog()}>模板</button>
    <button type="button" disabled={!!busy || creating || !available} className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground disabled:opacity-50"
      onClick={() => void openSkillDialog()}>技能</button>
    {selected && <span className="inline-flex max-w-full min-w-0 items-center gap-2 rounded-md bg-blue-50 px-2 py-1 text-xs text-blue-800 dark:bg-blue-950 dark:text-blue-200">
      <span className="truncate" title={valid ? selected.label : undefined}>{valid ? selected.label : "资料待核验"}</span>
      <button type="button" disabled={!!busy || creating} title="移除资料" aria-label="移除资料" onClick={() => update(owner, draft.text ? { text: draft.text } : undefined)}>
        <X className="size-3.5" />
      </button>
    </span>}
    {selectedSkill && <span className="inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md bg-violet-50 px-2 py-1 text-xs text-violet-800 dark:bg-violet-950 dark:text-violet-200">
      <span className="truncate">技能：{selectedSkill.name} v{selectedSkill.version}</span>
      <button type="button" disabled={!!busy || creating} title="移除技能" aria-label="移除技能" onClick={() => setSelectedSkill(null)}>
        <X className="size-3.5" />
      </button>
    </span>}
    {templateOpen && <div role="dialog" className="w-full rounded-lg border border-border bg-card p-3 text-xs shadow-sm">
      <div className="mb-2 flex items-center justify-between font-medium">
        <span>企业提示词模板</span>
        <button type="button" onClick={() => setTemplateOpen(false)}>关闭</button>
      </div>
      {orgPrompts.length === 0 ? <div className="text-muted-foreground">当前组织暂无可选模板</div> : (
        <div className="space-y-2">
          <div className="flex flex-wrap gap-1.5">
            {orgPrompts.map(p => (
              <button key={p.id} type="button" className={`rounded border px-2 py-1 ${activeTemplate?.id === p.id ? "border-blue-600 bg-blue-50 text-blue-700" : "border-border"}`}
                onClick={() => {
                  setActiveTemplate(p);
                  setTemplatePreview("");
                  setTemplateError("");
                  const defaults: Record<string, string> = {};
                  for (const v of (p.variables || [])) if (v.defaultValue) defaults[v.key] = v.defaultValue;
                  setTemplateVars(defaults);
                }}>{p.name}</button>
            ))}
          </div>
          {activeTemplate && <div className="space-y-2 border-t border-border pt-2">
            {activeTemplate.purpose && <div className="text-muted-foreground">{activeTemplate.purpose}</div>}
            {(activeTemplate.variables || []).map((v: any) => (
              <label key={v.key} className="block">
                <span className="mb-0.5 block">{v.label}{v.required ? " *" : ""}</span>
                {v.type === "select" ? (
                  <select value={templateVars[v.key] || ""} onChange={e => setTemplateVars(prev => ({ ...prev, [v.key]: e.target.value }))} className="w-full rounded border border-border bg-background px-2 py-1">
                    <option value="">请选择</option>
                    {(v.options || []).map((opt: string) => <option key={opt} value={opt}>{opt}</option>)}
                  </select>
                ) : (
                  <input type={v.type === "date" ? "date" : "text"} value={templateVars[v.key] || ""} onChange={e => setTemplateVars(prev => ({ ...prev, [v.key]: e.target.value }))} className="w-full rounded border border-border bg-background px-2 py-1" />
                )}
              </label>
            ))}
            {templateError && <div className="text-red-600">{templateError}</div>}
            <div className="flex gap-2">
              <button type="button" className="rounded border border-border px-2.5 py-1" onClick={() => void previewSelectedTemplate()}>校验并预览</button>
              {templatePreview && <button type="button" className="rounded bg-blue-600 px-2.5 py-1 text-white" onClick={applyTemplateToComposer}>填入输入框</button>}
            </div>
            {templatePreview && <div className="whitespace-pre-wrap rounded bg-muted/50 p-2 text-foreground">{templatePreview}</div>}
          </div>}
        </div>
      )}
    </div>}
    {skillOpen && <div role="dialog" className="w-full rounded-lg border border-border bg-card p-3 text-xs shadow-sm">
      <div className="mb-2 flex items-center justify-between font-medium">
        <span>企业可用技能（无脚本规则）</span>
        <button type="button" onClick={() => setSkillOpen(false)}>关闭</button>
      </div>
      {orgSkills.length === 0 ? <div className="text-muted-foreground">当前组织暂无可用的企业技能</div> : (
        <div className="space-y-1.5">
          {orgSkills.map(s => (
            <div key={s.id} className="flex items-start justify-between gap-2 rounded border border-border/70 p-2">
              <div className="min-w-0">
                <div className="font-medium">{s.name} <span className="text-muted-foreground">v{s.version}</span></div>
                <div className="text-muted-foreground">{s.description}</div>
              </div>
              <button type="button" className="shrink-0 rounded bg-blue-600 px-2 py-1 text-white" onClick={() => { setSelectedSkill(s); setSkillOpen(false); }}>选用</button>
            </div>
          ))}
        </div>
      )}
    </div>}
    {confirm && <div role="alert" className="flex w-full flex-wrap items-center gap-3 text-sm">
      <span>{stale ? "资料已变化，请重新选择。" : incompatible || busy ? "请先结束当前操作，移除附件、工具或自定义助手。" : "输入区已有草稿，是否带入所选资料？"}</span>
      <button type="button" onClick={() => update(owner, selected || draft.text || draft.locked ? { ...draft, pending: undefined } : undefined)}>保留草稿</button>
      {!incompatible && !busy && !stale && <button type="button" className="font-medium text-blue-600" onClick={apply}>合并到对话</button>}
    </div>}
    {!selected && (draft?.text || draft?.locked) && !pending && <>
      <span className="text-xs text-muted-foreground">{draft.locked ? "资料范围已失效，请重新选择。" : "未发送。请重新选择资料。"}</span>
      <button type="button" onClick={() => update(owner)}>清空并退出</button>
    </>}
    {busy && <button type="button" onClick={room?.stop} disabled={stopping} className="ml-auto text-red-600">
      {stopping ? "正在停止" : "停止生成"}
    </button>}
    {!!queue.length && <button type="button" onClick={room?.clearQueue}>取消排队（{queue.length}）</button>}
    {uncertain && <button type="button" onClick={() => room?.reconcile(uncertain)}>核对原消息状态</button>}
    {last?.question && selected && !busy && !disabled && !draft.text && (regenerate === selected.context
      ? <div className="flex w-full flex-wrap gap-2" role="alert">
          <span>按当前范围重新生成，可能新增费用。</span>
          <button type="button" onClick={() => setRegenerate(undefined)}>取消</button>
          <button type="button" className="text-blue-600" onClick={() => {
            setRegenerate(undefined);
            if (room?.state.getState().busy) return;
            const pick = { ...selected, context: crypto.randomUUID() };
            if (room?.enqueue(crypto.randomUUID(), last.question!, pick)) update(owner, { selected: pick, text: "" });
          }}>确认重新生成</button>
        </div>
      : <button type="button" onClick={() => setRegenerate(selected.context)}>重新生成</button>)}
    {notice && <span role="alert">{notice}</span>}
    {picker && <Picker work={work} close={() => setPicker(false)} />}
  </div>;
  if (!draft || (!selected && !draft.text && !draft.locked)) return props.children(accessory, !!pending);
  return <div ref={root} data-knowledge-composer>
    <TextComposer draft={draft.text} label="基于所选资料提问" topAccessory={accessory} sendLabel={busy ? "加入队列" : "发送"}
      status={draft.text.length > 6000 ? "问题不能超过 6000 字" : !valid ? "请重新选择资料" : busy ? "企业问答中" :
        uncertain ? "结果待核实" : last?.phase === "cancelled" ? "已停止" : last?.phase === "failed" ? "未完成" : "企业默认模型"}
      onDraftChange={text => update(owner, !selected && !pending && !text && !draft.locked ? undefined : { ...draft, text, submitted: undefined })}
      disabled={disabled} sending={creating} onSend={submit} />
  </div>;
}
