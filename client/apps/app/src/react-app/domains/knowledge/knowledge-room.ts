import { createContext, useContext } from "react";
import { createStore, useStore } from "zustand";
import { invalidateManagedInventory, readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { createDenClient, DenApiError, isDenSessionSnapshotCurrent, readDenSettings } from "@/app/lib/den";
import { getVerifiedDenIdentity } from "@/react-app/kernel/den-auth-context";
import { claimKnowledgeSlot } from "../session/sync/global-queue-drainer";
import { knowledgeOwner, questionText, resourceBindings, type KnowledgePick } from "./knowledge-selection";
import { answerSchema, followUp, KnowledgeFailure, readAnswer, turnDetail, turnList, type Answer, type Progress } from "./knowledge-stream";

type Identity = { org: string; user: string; workspace: string; session: string };
export type Turn = {
  clientMessageId: string; createdAt: string; turnId?: string; question?: string; pick?: KnowledgePick;
  /** 模板只有补充说明由员工输入。正文由服务端按版本渲染。 */
  supplement?: string;
  phase: Progress["phase"] | "queued" | "completed" | "failed" | "cancelled" | "unknown" | "revoked" | "source_changed" | "expired";
  reason?: string; result?: Answer;
};
type State = {
  turns: Turn[]; queue: string[]; busy?: string; stopping?: boolean; picking?: boolean;
  history?: "loading" | "failed" | "ready"; cursor?: string;
};
const empty = createStore<State>(() => ({ turns: [], queue: [] }));
const sessions = new Set<string>();

/** 仅关联最后一次提交的消息编号。普通对话未关联，不向企业服务提交其会话号。 */
function referenceKey(identity: Identity) {
  const { user, org, workspace, session } = identity;
  return `haoz.knowledge.v1:${knowledgeOwner(user, org, workspace, session)}`;
}

/** 不可用的本地存储只影响重启后自动定位，不回退到保存正文。 */
export function hasKnowledgeReference(identity: Identity) {
  const key = referenceKey(identity);
  if (sessions.has(key)) return true;
  try { return !!localStorage.getItem(key); } catch { return false; }
}

/** 同一会话的每次读写都由当前登录决定，URL 不放正文。 */
export function turnPath(identity: Pick<Identity, "workspace" | "session">, suffix = "", query: Record<string, string> = {}) {
  return `turns${suffix}?${new URLSearchParams({ workspaceId: identity.workspace, sessionId: identity.session, ...query })}`;
}

/** 详情须同时匹配本人的消息号和运行号；无效证据不恢复。 */
function fromDetail(value: unknown, messageId: string, turnId: string, pick?: KnowledgePick): Turn {
  const detail = turnDetail.parse(value);
  if (detail.turnId !== turnId || detail.clientMessageId !== messageId) throw new Error("轮次不符");
  const phase = detail.state === "running" ? "accepted" : detail.state;
  const result = phase === "completed" ? answerSchema.parse(value) : undefined;
  if (result && (detail.scope.mode === "none") !== (result.retrievalMode === "none")) throw new Error("资料范围不符");
  return { clientMessageId: messageId, turnId, phase, createdAt: detail.createdAt, question: detail.question, pick,
    reason: detail.reasonCode, result };
}

/** 只在当前会话保留展示内容。切换后销毁，历史从服务端重新验权。 */
export function createKnowledgeRoom(identity: Identity, refresh: () => Promise<void>) {
  const { org, workspace, session, user } = identity;
  const settings = readDenSettings();
  const api = createDenClient({ ...settings, token: settings.authToken });
  const snapshot = readManagedInventory().snapshot;
  const state = createStore<State>(() => ({ turns: [], queue: [] }));
  let lifetime = new AbortController();
  let inflight: AbortController | undefined;
  const current = () => {
    const auth = getVerifiedDenIdentity();
    return !lifetime.signal.aborted && !!snapshot && readManagedInventory().snapshot === snapshot
      && auth?.organizationId === org && auth.principalId === user && isDenSessionSnapshotCurrent(settings);
  };
  const update = (id: string, changes: Partial<Turn>) => {
    if (current()) state.setState(s => ({ turns: s.turns.map(t => t.clientMessageId === id ? { ...t, ...changes } : t) }));
  };
  const find = (id: string) => state.getState().turns.find(t => t.clientMessageId === id);

  /** 先让服务端决定终态，避免客户端主动断流被记成上游结果不明。 */
  async function cancelAccepted(id: string, turnId: string) {
    const controller = inflight;
    if (!current() || state.getState().busy !== id || !controller) return;
    try {
      await api.knowledge(org, turnPath(identity, `/${turnId}/cancel`), lifetime.signal, {});
    } catch { /* 取消回执也可能丢失，读流退出后仍按原消息查态。 */ }
    if (inflight === controller) controller.abort();
  }

  /** 失权、过期和版本变更的列表项绝不取正文。 */
  async function restore(summary: ReturnType<typeof turnList.parse>["items"][number], signal: AbortSignal, pick?: KnowledgePick): Promise<Turn> {
    const { turnId, clientMessageId, createdAt, state: phase } = summary;
    const ref = { turnId, clientMessageId, createdAt };
    if (phase === "revoked" || phase === "expired" || phase === "source_changed") return { ...ref, phase };
    try {
      const data = await api.knowledge(org, turnPath(identity, `/${turnId}`), signal);
      return fromDetail(data, clientMessageId, turnId, pick);
    } catch (error) {
      if (!(error instanceof DenApiError)) throw error;
      if (error.status === 410) return { ...ref, phase: "expired" };
      if (error.status === 409) return { ...ref, phase: "source_changed" };
      if ([403, 404].includes(error.status)) return { ...ref, phase: "revoked" };
      throw error;
    }
  }

  /** 只在重开或主动翻页时按本人会话查明细；限制同时读原件的请求数。 */
  async function history(cursor?: string) {
    const signal = lifetime.signal;
    if (!current() || state.getState().busy || state.getState().history === "loading") return;
    state.setState({ history: "loading" });
    try {
      const path = turnPath(identity, "", cursor ? { cursor } : {});
      const list = turnList.parse(await api.knowledge(org, path, signal));
      const rows: Turn[] = [];
      for (let i = 0; i < list.items.length; i += 3) {
        if (signal.aborted || !current()) return;
        rows.push(...await Promise.all(list.items.slice(i, i + 3).map(t => restore(t, signal))));
      }
      if (signal.aborted || !current()) return;
      const ids = new Set(rows.map(t => t.clientMessageId));
      state.setState(s => ({
        turns: [...rows.reverse(), ...(cursor ? s.turns.filter(t => !ids.has(t.clientMessageId)) : [])],
        history: "ready", cursor: list.nextCursor,
      }));
    } catch (error) {
      if (signal.aborted || !current()) return;
      if (error instanceof DenApiError && [401, 403, 426].includes(error.status)) {
        invalidateManagedInventory(error.status === 426 ? "incompatible" : "denied");
      } else state.setState({ history: "failed", ...(!cursor && { turns: [] }) });
    }
  }

  /** 服务端收到撤回信号后先丢弃所有展示数据，再复核清单，不等待下一次轮询。 */
  function invalidate() {
    if (!current()) return;
    invalidateManagedInventory("checking");
    void refresh();
  }

  /** 按原消息号查态；只有明确要求停止时才取消，查不到不能当成未计费。 */
  async function reconcile(item: Turn, stop = false) {
    const id = item.clientMessageId;
    const signal = lifetime.signal;
    if (!current()) return;
    try {
      const path = turnPath(identity, "", { clientMessageId: id });
      const list = turnList.parse(await api.knowledge(org, path, signal));
      const found = list.items.find(t => t.clientMessageId === id);
      if (!found || (item.turnId && item.turnId !== found.turnId)) throw new Error("未能核对");
      if (!current() || signal.aborted) return;
      const { turnId } = found;
      if (stop && ["accepted", "running"].includes(found.state)) {
        await api.knowledge(org, turnPath(identity, `/${turnId}/cancel`), signal, {});
      }
      if (!current() || signal.aborted) return;
      const fresh = await restore(found, signal, item.pick);
      if (!signal.aborted) update(id, { result: undefined, question: undefined, supplement: undefined, pick: undefined, ...fresh });
    } catch {
      if (!signal.aborted) update(id, { phase: "unknown", result: undefined });
    }
  }

  /** 只有队首获得发送权，出队前重新核对库存，失败后不自动执行其余问题。 */
  async function drain() {
    const { queue, turns, busy } = state.getState();
    const [id, ...remaining] = queue;
    const item = find(id);
    if (busy || !item?.pick || item.question === undefined || !current()) return;
    const previous = turns[turns.indexOf(item) - 1];
    const parentTurnId = followUp(previous && { ...previous, outcome: previous.result?.outcome }, item.pick);
    const release = claimKnowledgeSlot(session, id);
    const controller = inflight = new AbortController();
    state.setState({ busy: id, queue: remaining });
    const timeout = setTimeout(() => controller.abort(), 70_000);
    let submitted = false;
    try {
      if (!release) throw new KnowledgeFailure("busy");
      const revision = await api.getInventoryRevision(org);
      if (!current() || controller.signal.aborted || state.getState().stopping) return;
      if (revision !== item.pick.revision) throw new KnowledgeFailure("source_changed");
      submitted = true;
      const key = referenceKey(identity);
      sessions.add(key);
      try { localStorage.setItem(key, id); } catch { /* 本次登录可用内存中的会话引用。 */ }
      const body = await api.askKnowledge(org, { workspaceId: workspace, sessionId: session,
        question: item.supplement ?? item.question, clientMessageId: id, inventoryRevision: revision, scope: item.pick.scope,
        ...(parentTurnId ? { parentTurnId } : {}),
        ...resourceBindings(item.pick) }, controller.signal);
      const result = await readAnswer(body, progress => {
        update(id, progress);
        if (progress.phase === "accepted" && state.getState().stopping) void cancelAccepted(id, progress.turnId);
      });
      const instructions = snapshot?.resources.prompts.filter(p => p.kind === "instruction") ?? [];
      if (instructions.length !== result.applied.instructions.length ||
        !instructions.every(item => result.applied.instructions.some(ref => ref.id === item.id && ref.revision === item.revision)) ||
        (item.pick.scope.mode === "none") !== (result.retrievalMode === "none") ||
        item.pick.skill?.id !== result.applied.skill?.id || item.pick.skill?.revision !== result.applied.skill?.revision ||
        item.pick.template?.id !== result.applied.template?.id || item.pick.template?.revision !== result.applied.template?.revision) {
        throw new KnowledgeFailure("revision_conflict");
      }
      update(id, { turnId: result.turnId, result, phase: "completed" });
    } catch (error) {
      if (!current()) return;
      if (error instanceof KnowledgeFailure || (error instanceof DenApiError && error.status < 500)) {
        const reason = error instanceof DenApiError
          ? error.status === 400 ? error.code : String(error.status)
          : error.message;
        if (["401", "403", "404", "409", "access_revoked", "source_changed", "revision_conflict", "feature_disabled", "not_found"].includes(reason)) {
          invalidate();
          return;
        }
        if (reason === "426") {
          invalidateManagedInventory("incompatible");
          return;
        }
        update(id, { phase: reason === "cancelled" ? "cancelled" : "failed", reason });
      } else if (!submitted) update(id, { phase: "failed", reason: "offline" });
      else await reconcile(find(id)!, !!state.getState().stopping);
    } finally {
      clearTimeout(timeout);
      release?.();
      if (current()) {
        inflight = undefined;
        if (!submitted && (controller.signal.aborted || state.getState().stopping)) update(id, { phase: "cancelled" });
        const runNext = !state.getState().stopping && find(id)?.phase === "completed";
        if (!runNext) clearQueue();
        state.setState({ busy: undefined, stopping: false });
        if (runNext) void drain();
      }
    }
  }

  /** 排队只存编号，正文来自内存里的当前会话；双击或重复交接不重复入队。 */
  function enqueue(id: string, text: string, pick: KnowledgePick) {
    const { turns, queue } = state.getState();
    if (!current() || pick.revision !== snapshot?.revision || (!text.trim() && !pick.template) || text.length > 6000
      || find(id) || queue.length >= 3 || state.getState().stopping || state.getState().history === "loading") return false;
    const groups = snapshot?.resources;
    if (!groups || (pick.scope.mode === "none" && !pick.template && !pick.skill && !groups.prompts.some(p => p.kind === "instruction"))
      || (pick.skill && !groups.skills.some(s => s.id === pick.skill?.id && s.revision === pick.skill.revision))
      || (pick.template && !groups.prompts.some(p => p.kind === "template" &&
        p.id === pick.template?.id && p.revision === pick.template.revision))) return false;
    const item: Turn = {
      clientMessageId: id, createdAt: new Date().toISOString(), phase: "queued", pick,
      question: questionText(text, pick.template), supplement: pick.template ? text : undefined,
    };
    state.setState({ turns: [...turns, item], queue: [...queue, id] });
    void drain();
    return true;
  }

  /** 未出队的问题不触碰服务端。 */
  function clearQueue() {
    const { queue } = state.getState();
    queue.forEach(id => update(id, { phase: "cancelled" }));
    state.setState({ queue: [] });
  }

  return {
    identity, state, enqueue, reconcile, clearQueue, history, invalidate,
    /** 未受理时等待受理帧；已经受理则直接取消本人的当前轮次。 */
    stop() {
      const { busy, stopping } = state.getState();
      if (!busy || stopping || !inflight) return;
      state.setState({ stopping: true });
      clearQueue();
      const turnId = find(busy)?.turnId;
      if (turnId) void cancelAccepted(busy, turnId);
    },
    /** 开发模式下 React 可能重挂载，旧请求不能写回新一代。 */
    connect() {
      lifetime = new AbortController();
      if (hasKnowledgeReference(identity)) void history();
      return () => {
        lifetime.abort();
        inflight?.abort();
        state.setState({ turns: [], queue: [] }, true);
      };
    },
  };
}

export const RoomContext = createContext<ReturnType<typeof createKnowledgeRoom> | null>(null);

/** 消息区与编辑器共享同一份短期状态。 */
export function useKnowledgeRoom() {
  const room = useContext(RoomContext);
  return { room, ...useStore(room?.state ?? empty) };
}
