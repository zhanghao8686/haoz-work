/** @jsxImportSource react */
import { createContext, useContext, Component, useCallback, useMemo, useState, type ReactNode } from "react";
import { BookOpen, ChevronDown, X } from "lucide-react";
import { readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { ManagedResourcePicker, type ResourceChoice } from "./managed-resource-picker";
import type { InventoryAccess } from "./knowledge-selection";
import { useComposerStateStore } from "../surface/composer-state-store";
import { TextComposer } from "../surface/composer/text-composer";
import { KnowledgeBaseView } from "./knowledge-base-view";
import { editableTemplate, knowledgeEditorText, knowledgeOwner, mergeQuestion, noKnowledge, safeDraft, type KnowledgePick, type KnowledgeSelection } from "./knowledge-selection";
import { createKnowledgeRoom, hasKnowledgeReference, RoomContext, useKnowledgeRoom } from "./knowledge-room";

type Workspace = InventoryAccess & {
  user: string;
  org: string;
  workspace: string;
  session: string | null;
  draftOwner?: string | null;
  createSession: () => Promise<string | null>;
};
type RoomProps = { value: Workspace | null; room: ReturnType<typeof createKnowledgeRoom> | null; identity: string };

/** 房间只在提交挂载后建立，切换身份时销毁旧连接和草稿。 */
class RoomLifetime extends Component<RoomProps> {
  private stop?: () => void;

  /** 筛掉旧版本选择，保留仍有效的员工输入。 */
  private sync(previous?: RoomProps) {
    const { value, room, identity } = this.props;
    if (previous?.room !== room) {
      this.stop?.();
      this.stop = room?.connect();
    }
    if ((previous && identity !== previous.identity) || value?.inventory.status === "signed_out" || value?.inventory.status === "denied") {
      useComposerStateStore.setState({ knowledgeDrafts: {} });
      return;
    }
    if (previous?.value?.inventory === value?.inventory) return;
    const store = useComposerStateStore.getState();
    for (const [owner, draft] of Object.entries(store.knowledgeDrafts)) {
      const next = safeDraft(draft, value?.inventory.snapshot?.revision);
      if (draft !== next) store.setKnowledgeDraft(owner, next);
    }
  }

  /** 挂载时核验。 */
  componentDidMount() { this.sync(); }
  /** 由上层会话或分发清单变化驱动。 */
  componentDidUpdate(previous: RoomProps) { this.sync(previous); }
  /** 工作区退出时停止未完成的网络请求。 */
  componentWillUnmount() {
    this.stop?.();
    useComposerStateStore.setState({ knowledgeDrafts: {} });
  }
  /** 仅管理连接。 */
  render() { return null; }
}

/** 一次性交接由业务编号标识，只有编辑器实际挂载才领取。 */
class DraftTransfer extends Component<{ claim: () => void }> {
  /** 领取前在调用方再次对照当前草稿。 */
  componentDidMount() { this.props.claim(); }
  /** 交接不产生额外 DOM。 */
  render() { return null; }
}

const KnowledgeWorkspace = createContext<Workspace | null>(null);

/** 只给当前主对话创建短期问答上下文。 */
export function KnowledgeProvider({ value, children }: { value: Workspace | null; children: ReactNode }) {
  const room = useMemo(() => value?.session && value.inventory.snapshot?.organizationId === value.org
    ? createKnowledgeRoom({ user: value.user, org: value.org, workspace: value.workspace, session: value.session }, value.refresh) : null,
  [value?.user, value?.org, value?.workspace, value?.session, value?.inventory.snapshot, value?.refresh]);
  const identity = JSON.stringify([value?.user, value?.org, value?.workspace]);
  return <KnowledgeWorkspace.Provider value={value}><RoomContext.Provider value={room}>
    <RoomLifetime value={value} room={room} identity={identity} />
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
  const ref = useCallback((dialog: HTMLDialogElement | null) => {
    if (!dialog) return;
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
  const [localPicker, setPicker] = useState(false);
  const [exited, setExited] = useState(false);
  const { room, turns, busy, stopping, queue, picking, history, cursor } = useKnowledgeRoom();
  const picker = localPicker || picking;
  /** 从原消息触发的重选和直接点击选择器使用同一关闭动作。 */
  function closePicker() {
    setPicker(false);
    if (picking) room?.state.setState({ picking: false });
  }
  const last = turns.at(-1);
  const [creating, setCreating] = useState(false);
  const [notice, setNotice] = useState("");
  const [regenerate, setRegenerate] = useState<string>();
  const draft = useComposerStateStore(s => s.knowledgeDrafts[owner]);
  const update = useComposerStateStore(s => s.setKnowledgeDraft);
  const snapshot = work.inventory.snapshot;
  const pending = draft?.pending;
  const available = snapshot && snapshot.organizationId === work.org;
  const instructions = available ? snapshot.resources.prompts.filter(p => p.kind === "instruction") : [];
  const mandatory = !!instructions.length;
  const instructionPick = useMemo(() => mandatory && snapshot ? noKnowledge(snapshot.revision) : undefined, [mandatory, snapshot]);
  const selected = draft?.selected ?? (!draft?.locked ? instructionPick : undefined);
  const linked = !!work.session && hasKnowledgeReference({ ...work, session: work.session });
  const valid = available && selected?.revision === snapshot.revision;
  const original = draft?.text || props.draft;
  const editorText = knowledgeEditorText(draft, work.session, mandatory ? props.draft : "");
  const canContinue = selected && (selected.scope.mode !== "none" || selected.skill || selected.template || mandatory);
  const incompatible = props.unsupported || props.blocked || creating;
  const stale = pending && (!available || pending.revision !== snapshot.revision);
  const confirm = pending && (original || incompatible || stale || busy);
  const uncertain = !busy && turns.find(t => t.phase === "unknown" || t.phase === "accepted");
  const disabled = !!(incompatible || !canContinue || !valid || pending || history === "loading" || uncertain || stopping || queue.length >= 3 || editorText.length > 6000);

  /** 只保留连续提问所需的范围。已用模板的实参必须经本人再次确认。 */
  function afterSend(pick: KnowledgePick) {
    const next = pick.template ? { ...pick, template: undefined, context: crypto.randomUUID() } : pick;
    return { text: "", selected: next };
  }

  /** 首次只建空壳；由实际会话的编辑器核验并领取一次性交接。 */
  async function submit() {
    if (disabled || !selected || (!editorText.trim() && !selected.template) || useComposerStateStore.getState().knowledgeDrafts[owner] !== draft) return;
    const id = crypto.randomUUID();
    setNotice("");
    if (room) {
      if (room.enqueue(id, editorText, selected)) {
        if (!draft && props.draft) props.change("");
        update(owner, afterSend(selected));
      } else setNotice("当前无法发送，请重新核验资料。");
      return;
    }
    if (work.session) return;
    if (!draft && props.draft) props.change("");
    const restore = draft ?? { selected, text: editorText };
    const held = { ...restore, selected, submitted: id };
    update(owner, held);
    setCreating(true);
    try {
      const session = await work.createSession();
      const target = knowledgeOwner(work.user, work.org, work.workspace, session);
      const drafts = useComposerStateStore.getState().knowledgeDrafts;
      if (drafts[owner] !== held) return;
      if (!target || drafts[target] || readManagedInventory().snapshot !== snapshot) {
        update(owner, restore);
        setNotice("会话或资料已变化，请核验后再发送。");
        return;
      }
      update(target, held);
      update(owner);
    } catch {
      if (useComposerStateStore.getState().knowledgeDrafts[owner] === held) update(owner, restore);
      setNotice("会话创建失败，请重试。");
    } finally { setCreating(false); }
  }
  /** 避免同一份交接草稿重复提交。 */
  function claimSubmission() {
    if (!room || !draft?.submitted || !selected || disabled || useComposerStateStore.getState().knowledgeDrafts[owner] !== draft) return;
    const sent = room.enqueue(draft.submitted, draft.text, selected);
    update(owner, sent ? afterSend(selected) : { text: draft.text, selected });
    if (!sent) setNotice("未提交，请重新核验资料。");
  }
  /** 选择资料时保留主动选择的模板、技能和未发送说明。 */
  function apply() {
    if (useComposerStateStore.getState().knowledgeDrafts[owner] !== draft) return;
    if (!pending || !available || pending.revision !== snapshot.revision || incompatible) return;
    if (props.draft && !draft.text) props.change("");
    setExited(false);
    update(owner, { selected: { ...pending, template: selected?.template, skill: selected?.skill }, text: mergeQuestion(original, pending.draftText) });
  }
  const root = useCallback((element: HTMLDivElement | null) => {
    if (!picker && !pending) element?.querySelector<HTMLElement>('[contenteditable="true"]')?.focus();
  }, [selected, picker, pending]);
  /** 防止个人发送通道接触企业模板正文；仅移动员工自己填写的补充说明。 */
  function applyResource(choice: ResourceChoice) {
    if (!available || incompatible || pending || readManagedInventory().snapshot !== snapshot) return;
    const base = valid && selected ? selected : noKnowledge(snapshot.revision);
    if (props.draft && !draft?.text) props.change("");
    const pick = { ...base, context: crypto.randomUUID() };
    if (choice.kind === "template") pick.template = choice.value;
    else pick.skill = choice.value;
    setExited(false);
    setNotice("");
    update(owner, { selected: pick, text: original });
  }

  /** 移除最后一个受管对象后，需要员工明确退出，不能把草稿交给个人模型。 */
  function remove(kind: "scope" | "template" | "skill") {
    if (!selected || !valid) return;
    const next = { ...selected, context: crypto.randomUUID() };
    if (kind === "scope") Object.assign(next, noKnowledge(selected.revision));
    else delete next[kind];
    update(owner, { selected: next, text: draft?.text ?? "" });
  }

  const locked = draft?.locked || (linked && !exited && !selected);
  const waiting = !available && work.inventory.status !== "signed_out";
  const selectedTemplate = valid ? selected?.template : undefined;
  const selectedSkill = valid ? selected?.skill : undefined;
  const canRegenerate = !!(last?.question && !last.pick?.template && !last.result?.applied.template && !selectedTemplate);
  if (!available && !draft && !picker && !linked && !waiting) return props.children();
  const accessory = <div className="flex min-w-0 flex-wrap items-center gap-2 px-4 pt-3 text-sm">
    {pending && !confirm && <DraftTransfer key={pending.context} claim={apply} />}
    {room && draft?.submitted && selected && !disabled && <DraftTransfer key={draft.submitted} claim={claimSubmission} />}
    {!available && !picker && <KnowledgeBaseView inventory={work.inventory} refresh={work.refresh} />}
    {history === "loading" && <span role="status" className="text-xs text-muted-foreground">正在核验企业记录…</span>}
    {room && history !== "loading" && (cursor || history === "failed") &&
      <button type="button" className="text-xs text-blue-600 hover:underline" disabled={!!busy} onClick={() => room.history(cursor)}>
        {history === "failed" ? "企业记录加载失败，重试" : "加载更早的企业记录"}
      </button>}
    <button type="button" disabled={!!busy || creating || !available} className="inline-flex items-center gap-1 text-blue-600 hover:underline dark:text-blue-400 disabled:opacity-50"
      onClick={() => setPicker(true)}><BookOpen className="size-4" />知识范围<ChevronDown className="size-3" /></button>
    {available && (["template", "skill"] as const).map(kind =>
      <ManagedResourcePicker key={`${snapshot.revision}-${kind}`} kind={kind} snapshot={snapshot}
        disabled={!!busy || !!pending || incompatible} refresh={work.refresh} current={selectedTemplate}
        previous={kind === "template" && !selectedTemplate ? editableTemplate(last?.pick, snapshot.revision) : undefined}
        supplement={original} merge={!!props.draft && !draft?.text} apply={applyResource} />)}
    {mandatory && <span className="text-xs text-muted-foreground">企业指令 · {instructions.length} 条</span>}
    {incompatible && (mandatory || selected) && <p role="status" className="text-xs text-muted-foreground">
      {props.unsupported ? "请移除个人附件、工具或自定义助手后再使用企业资源。" : "请等待当前操作结束。"}
    </p>}
    {selected && selected.scope.mode !== "none" && <span className="inline-flex max-w-full min-w-0 items-center gap-2 rounded-md bg-blue-50 px-2 py-1 text-xs text-blue-800 dark:bg-blue-950 dark:text-blue-200">
      <span className="truncate" title={valid ? selected.label : undefined}>{valid ? selected.label : "资料待核验"}</span>
      <button type="button" disabled={!!busy || creating || !!pending} aria-label="移除资料" onClick={() => remove("scope")}>
        <X className="size-3.5" />
      </button>
    </span>}
    {selectedTemplate && <span className="inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md bg-muted px-2 py-1 text-xs">
      <span className="truncate">模板 · {selectedTemplate.name} v{selectedTemplate.version}</span>
      <button type="button" disabled={creating || !!pending} aria-label="移除模板" onClick={() => remove("template")}>
        <X className="size-3.5" />
      </button>
    </span>}
    {selectedSkill && <span className="inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md bg-muted px-2 py-1 text-xs">
      <span className="truncate">技能 · {selectedSkill.name} v{selectedSkill.version}</span>
      <button type="button" disabled={creating || !!pending} aria-label="移除技能" onClick={() => remove("skill")}>
        <X className="size-3.5" />
      </button>
    </span>}
    {selectedTemplate && <details className="w-full min-w-0 text-xs text-muted-foreground">
      <summary className="cursor-pointer">查看本次模板内容</summary>
      <p className="mt-2 max-h-32 overflow-auto whitespace-pre-wrap [overflow-wrap:anywhere]">{selectedTemplate.preview}</p>
    </details>}
    {confirm && <div role="alert" className="flex w-full flex-wrap items-center gap-3 text-sm">
      <span>{stale ? "资料已变化，请重新选择。" : incompatible || busy ? "请先结束当前操作，移除附件、工具或自定义助手。" : "输入区已有草稿，是否带入所选资料？"}</span>
      <button type="button" onClick={() => update(owner, selected || draft.text || draft.locked ? { ...draft, pending: undefined } : undefined)}>保留草稿</button>
      {!incompatible && !busy && !stale && <button type="button" className="font-medium text-blue-600" onClick={apply}>合并到对话</button>}
    </div>}
    {!pending && !busy && (locked || (!canContinue && (draft?.text || selected))) && <>
      <span className="text-xs text-muted-foreground">{draft?.locked ? "原选择已失效，请重新选择企业资源。" : "请重新选择企业资源。"}</span>
      <button type="button" onClick={() => { setExited(true); update(owner); }}>{mandatory ? "清空并重新核验" : "清空并退出"}</button>
    </>}
    {busy && <button type="button" onClick={room?.stop} disabled={stopping} className="ml-auto text-red-600">
      {stopping ? "正在停止" : "停止生成"}
    </button>}
    {!!queue.length && <button type="button" onClick={room?.clearQueue}>取消排队（{queue.length}）</button>}
    {uncertain && <button type="button" onClick={() => room?.reconcile(uncertain)}>核对原消息状态</button>}
    {canRegenerate && last && selected && !busy && !disabled && !draft?.text && (regenerate === selected.context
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
    {picker && <Picker work={work} close={closePicker} />}
  </div>;
  if ((!selected && !locked && !draft?.text) || (props.unsupported && !draft?.selected && !draft?.text)) {
    return props.children(accessory, !!pending || mandatory || waiting || !!locked);
  }
  return <div ref={root} data-knowledge-composer>
    <TextComposer draft={editorText} hasStructuredInput={!!selectedTemplate}
      label={selectedTemplate ? "补充说明（可选）" : selected?.scope.mode === "none" ? "输入企业问题" : "基于所选资料提问"} topAccessory={accessory} sendLabel={busy ? "加入队列" : "发送"}
      status={editorText.length > 6000 ? "问题不能超过 6000 字" : !valid ? "请重新选择资料" : busy ? "企业问答中" :
        uncertain ? "结果待核实" : last?.phase === "cancelled" ? "已停止" : last?.phase === "failed" ? "未完成" : "企业默认模型"}
      onDraftChange={text => {
        if (props.draft && !draft && mandatory) props.change("");
        update(owner, !selected && !pending && !text && !locked ? undefined : { ...draft, selected, locked, text, submitted: undefined });
      }}
      disabled={disabled} sending={creating} onSend={submit} />
  </div>;
}
