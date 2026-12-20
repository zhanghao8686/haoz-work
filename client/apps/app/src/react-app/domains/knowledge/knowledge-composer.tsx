/** @jsxImportSource react */
import { createContext, useContext, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { BookOpen, ChevronDown, X } from "lucide-react";
import type { useManagedInventory } from "../cloud/use-managed-inventory";
import { useComposerStateStore } from "../session/surface/composer-state-store";
import { TextComposer } from "../session/surface/composer/text-composer";
import { KnowledgeBaseView } from "./knowledge-base-view";
import { knowledgeOwner, mergeQuestion, type KnowledgeSelection } from "./knowledge-selection";

type Workspace = ReturnType<typeof useManagedInventory> & {
  user: string;
  org: string;
  workspace: string;
  session: string | null;
  draftOwner?: string | null;
};
export const KnowledgeWorkspace = createContext<Workspace | null>(null);

/** 目录与输入区只提交待确认选择，不代用户发送。 */
export function bringKnowledge(work: Workspace, selection: KnowledgeSelection, label: string) {
  const owner = knowledgeOwner(work.user, work.org, work.workspace, work.session || work.draftOwner);
  const snapshot = work.inventory.snapshot;
  if (!owner || !snapshot || snapshot.organizationId !== work.org) return false;
  const store = useComposerStateStore.getState();
  store.setKnowledgeDraft(owner, {
    ...(store.knowledgeDrafts[owner] ?? { text: "" }), pending: { ...selection, label, revision: snapshot.revision },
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
  children: (accessory?: ReactNode) => ReactNode;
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
  const draft = useComposerStateStore(s => s.knowledgeDrafts[owner]);
  const update = useComposerStateStore(s => s.setKnowledgeDraft);
  const root = useRef<HTMLDivElement>(null);
  const snapshot = work.inventory.snapshot;
  const pending = draft?.pending;
  const selected = draft?.selected;
  const available = snapshot && snapshot.organizationId === work.org;
  const valid = available && selected?.revision === snapshot.revision;
  const original = draft?.text || props.draft;
  const incompatible = props.unsupported || props.blocked;
  const stale = pending && (!available || pending.revision !== snapshot.revision);
  const confirm = pending && (original || incompatible || stale);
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
  if (!available && !draft && !picker) return props.children();
  const accessory = <div className="flex min-w-0 flex-wrap items-center gap-2 px-4 pt-3 text-sm">
    <button type="button" className="inline-flex items-center gap-1 text-blue-600 hover:underline dark:text-blue-400"
      onClick={() => setPicker(true)}><BookOpen className="size-4" />知识范围<ChevronDown className="size-3" /></button>
    {selected && <span className="inline-flex max-w-full min-w-0 items-center gap-2 rounded-md bg-blue-50 px-2 py-1 text-xs text-blue-800 dark:bg-blue-950 dark:text-blue-200">
      <span className="truncate" title={valid ? selected.label : undefined}>{valid ? selected.label : "资料待核验"}</span>
      <button type="button" title="移除资料" aria-label="移除资料" onClick={() => update(owner, draft.text ? { text: draft.text } : undefined)}>
        <X className="size-3.5" />
      </button>
    </span>}
    {confirm && <div role="alert" className="flex w-full flex-wrap items-center gap-3 text-sm">
      <span>{stale ? "资料已变化，请重新选择。" : incompatible ? "请先结束当前操作，移除附件和工具。" : "输入区已有草稿，是否带入所选资料？"}</span>
      <button type="button" onClick={() => update(owner, selected || draft.text ? { ...draft, pending: undefined } : undefined)}>保留草稿</button>
      {!incompatible && !stale && <button type="button" className="font-medium text-blue-600" onClick={apply}>合并到对话</button>}
    </div>}
    {!selected && draft?.text && !pending && <>
      <span className="text-xs text-muted-foreground">未发送。请重新选择资料。</span>
      <button type="button" onClick={() => update(owner)}>清空并退出</button>
    </>}
    {picker && <Picker work={work} close={() => setPicker(false)} />}
  </div>;
  if (!draft || (!selected && !draft.text)) return props.children(accessory);
  return <div ref={root} data-knowledge-composer>
    <TextComposer draft={draft.text} label="基于所选资料提问" topAccessory={accessory} sendLabel="发送"
      onDraftChange={text => update(owner, !selected && !pending && !text ? undefined : { ...draft, text })}
      disabled sending={false} onSend={() => {}} />
  </div>;
}
