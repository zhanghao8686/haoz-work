import { createContext, useContext } from "react";
import { createStore, useStore } from "zustand";
import { readManagedInventory } from "@/app/cloud/desktop-cloud-sync";
import { createDenClient, DenApiError, isDenSessionSnapshotCurrent, readDenSettings } from "@/app/lib/den";
import { getVerifiedDenIdentity } from "@/react-app/kernel/den-auth-context";
import { claimKnowledgeSlot } from "../session/sync/global-queue-drainer";
import type { KnowledgePick } from "./knowledge-selection";
import { answerSchema, followUp, KnowledgeFailure, readAnswer, turnDetail, turnList, type Answer, type Progress } from "./knowledge-stream";

type Identity = { org: string; user: string; workspace: string; session: string };
export type Turn = {
  clientMessageId: string; createdAt: string; turnId?: string; question?: string; pick?: KnowledgePick;
  phase: Progress["phase"] | "queued" | "completed" | "failed" | "cancelled" | "unknown" | "revoked" | "source_changed" | "expired";
  reason?: string; result?: Answer;
};
type State = { turns: Turn[]; queue: string[]; busy?: string; stopping?: boolean; picking?: boolean };
const empty = createStore<State>(() => ({ turns: [], queue: [] }));

/** 同一会话的每次读写都由当前登录决定，URL 不放正文。 */
export function turnPath(identity: Pick<Identity, "workspace" | "session">, suffix = "", query: Record<string, string> = {}) {
  return `turns${suffix}?${new URLSearchParams({ workspaceId: identity.workspace, sessionId: identity.session, ...query })}`;
}

/** 详情须同时匹配本人的消息号和运行号；无效证据不恢复。 */
function fromDetail(value: unknown, messageId: string, turnId: string, pick?: KnowledgePick): Turn {
  const detail = turnDetail.parse(value);
  if (detail.turnId !== turnId || detail.clientMessageId !== messageId) throw new Error("轮次不符");
  const phase = detail.state === "running" ? "accepted" : detail.state;
  return { clientMessageId: messageId, turnId, phase, createdAt: detail.createdAt, question: detail.question, pick,
    reason: detail.reasonCode, result: phase === "completed" ? answerSchema.parse(value) : undefined };
}

/** 只在当前会话保留展示内容。切换后销毁，历史从服务端重新验权。 */
export function createKnowledgeRoom(identity: Identity) {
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

  /** 按原消息号查态；只有明确要求停止时才取消，查不到不能当成未计费。 */
  async function reconcile(item: Turn, stop = false) {
    const id = item.clientMessageId;
    if (!current()) return;
    try {
      const path = turnPath(identity, "", { clientMessageId: id });
      const list = turnList.parse(await api.knowledge(org, path, lifetime.signal));
      const found = list.items.find(t => t.clientMessageId === id);
      if (!found || (item.turnId && item.turnId !== found.turnId)) throw new Error("未能核对");
      if (!current()) return;
      const { turnId } = found;
      if (["revoked", "expired", "source_changed"].includes(found.state)) {
        update(id, { turnId, phase: found.state as Turn["phase"], result: undefined, question: undefined, pick: undefined });
        return;
      }
      if (stop && ["accepted", "running"].includes(found.state)) {
        await api.knowledge(org, turnPath(identity, `/${turnId}/cancel`), lifetime.signal, {});
      }
      if (!current()) return;
      const data = await api.knowledge(org, turnPath(identity, `/${turnId}`), lifetime.signal);
      update(id, fromDetail(data, id, turnId, item.pick));
    } catch {
      update(id, { phase: "unknown", result: undefined });
    }
  }

  /** 只有队首获得发送权，出队前重新核对库存，失败后不自动执行其余问题。 */
  async function drain() {
    const { queue, turns, busy } = state.getState();
    const [id, ...remaining] = queue;
    const item = find(id);
    if (busy || !item?.pick || !item.question || !current()) return;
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
      if (!current() || controller.signal.aborted) return;
      if (revision !== item.pick.revision) throw new KnowledgeFailure("source_changed");
      submitted = true;
      const body = await api.askKnowledge(org, { workspaceId: workspace, sessionId: session,
        question: item.question, clientMessageId: id, inventoryRevision: revision, scope: item.pick.scope,
        ...(parentTurnId ? { parentTurnId } : {}) }, controller.signal);
      const result = await readAnswer(body, progress => update(id, progress));
      update(id, { turnId: result.turnId, result, phase: "completed" });
    } catch (error) {
      if (!current()) return;
      if (error instanceof KnowledgeFailure || (error instanceof DenApiError && error.status < 500)) {
        const reason = error instanceof DenApiError ? String(error.status) : error.message;
        update(id, { phase: reason === "cancelled" ? "cancelled" : "failed", reason });
      } else if (!submitted) update(id, { phase: "failed", reason: "offline" });
      else await reconcile(find(id)!, !!state.getState().stopping);
    } finally {
      clearTimeout(timeout);
      release?.();
      if (current()) {
        inflight = undefined;
        if (!submitted && controller.signal.aborted) update(id, { phase: "cancelled" });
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
    if (!current() || pick.revision !== snapshot?.revision || !text.trim() || text.length > 6000
      || find(id) || queue.length >= 3 || state.getState().stopping) return false;
    const item: Turn = { clientMessageId: id, createdAt: new Date().toISOString(), phase: "queued", pick, question: text };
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
    identity, state, enqueue, reconcile, clearQueue,
    /** 中止本地读流后由原消息号确认服务端最终状态。 */
    stop() {
      if (!inflight) return;
      state.setState({ stopping: true });
      clearQueue();
      inflight.abort();
    },
    /** 开发模式下 React 可能重挂载，旧请求不能写回新一代。 */
    connect() {
      lifetime = new AbortController();
      return () => {
        lifetime.abort();
        inflight?.abort();
        state.setState({ turns: [], queue: [], busy: undefined, stopping: false });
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
