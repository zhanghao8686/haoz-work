import { z } from "zod";

/** 不经 JS number 中转数据库 bigint。 */
export const knowledgeId = z.string().regex(/^[1-9]\d{0,18}$/).refine(id =>
  id.length < 19 || id <= "9223372036854775807");
export type KnowledgeScope =
  | { mode: "allAuthorized" }
  | { mode: "kbs"; kbIds: string[] }
  | { mode: "documents"; kbIds: string[]; documentIds: string[] };
export type KnowledgeSelection = { scope: KnowledgeScope; draftText: string };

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
