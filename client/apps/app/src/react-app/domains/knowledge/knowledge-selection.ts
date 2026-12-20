import { z } from "zod";

/** 不经 JS number 中转数据库 bigint。 */
export const knowledgeId = z.string().regex(/^[1-9]\d{0,18}$/).refine(id =>
  id.length < 19 || id <= "9223372036854775807");
export type KnowledgeScope =
  | { mode: "allAuthorized" }
  | { mode: "kbs"; kbIds: string[] }
  | { mode: "documents"; kbIds: string[]; documentIds: string[] };
export type KnowledgeSelection = { scope: KnowledgeScope; draftText: string };
export type KnowledgePick = KnowledgeSelection & { label: string; revision: string; context?: string };
export type KnowledgeDraft = { text: string; selected?: KnowledgePick; pending?: KnowledgePick; submitted?: string; locked?: boolean };

/** 核验失败时不保留选择或已提交的正文，空编辑器也不能静默切回个人发送。 */
export function safeDraft(draft: KnowledgeDraft, revision?: string): KnowledgeDraft | undefined {
  if ((!draft.selected && !draft.pending && !draft.submitted)
    || (revision && (!draft.selected || draft.selected.revision === revision)
      && (!draft.pending || draft.pending.revision === revision))) return draft;
  return draft.selected || draft.text ? { text: draft.submitted ? "" : draft.text, locked: true } : undefined;
}

/** 不用字符串拼接分隔符，避免不同工作区和会话碰撞。 */
export function knowledgeOwner(user?: string | null, org?: string | null, workspace?: string | null, session?: string | null) {
  return user && org && workspace && session ? JSON.stringify([user, org, workspace, session]) : null;
}

/** 保留员工输入，不把资料标题当成问题。 */
export function mergeQuestion(current: string, incoming: string) {
  return [current, incoming].filter(Boolean).join("\n");
}

/** 搜索词不等同于员工的问题，选资料只带入真实范围。 */
export function knowledgeSelection(kbId: string, doc?: { id: string; kbId: string }): KnowledgeSelection {
  const kbIds = [knowledgeId.parse(kbId)];
  if (doc && doc.kbId !== kbId) throw new Error("文件不属于当前库");
  return {
    scope: doc
      ? { mode: "documents", kbIds, documentIds: [knowledgeId.parse(doc.id)] }
      : { mode: "kbs", kbIds },
    draftText: "",
  };
}
