import { z } from "zod";
import type { TemplateSelection, UsedResource } from "@openwork/types/den/managed-resources";

/** 不经 JS number 中转数据库 bigint。 */
export const knowledgeId = z.string().regex(/^[1-9]\d{0,18}$/).refine(id =>
  id.length < 19 || id <= "9223372036854775807");
export type KnowledgeScope =
  | { mode: "none" }
  | { mode: "allAuthorized" }
  | { mode: "kbs"; kbIds: string[] }
  | { mode: "documents"; kbIds: string[]; documentIds: string[] };
export type KnowledgeSelection = { scope: KnowledgeScope; draftText: string };
export type KnowledgePick = KnowledgeSelection & {
  label: string; revision: string; context?: string;
  template?: TemplateSelection;
  skill?: UsedResource;
};

/** 除标识、修订与变量外，不向服务端提交任何企业正文、来源或执行内容。 */
export function resourceBindings({ template, skill }: KnowledgePick) {
  return {
    ...(template && { template: { id: template.id, revision: template.revision, values: template.values } }),
    ...(skill && { skill: { id: skill.id, revision: skill.revision } }),
  };
}

/** 模板和技能各自独立，未选库绝不能默认成全部知识库。 */
export function noKnowledge(revision: string): KnowledgePick {
  return { label: "未选知识库", scope: { mode: "none" }, revision, draftText: "", context: crypto.randomUUID() };
}
export type KnowledgeDraft = { text: string; selected?: KnowledgePick; pending?: KnowledgePick; submitted?: string; locked?: boolean };

/** 首次建会话时，已提交的正文由队列领取，避免新编辑器初始化后把它写回草稿。 */
export function knowledgeEditorText(draft: KnowledgeDraft | undefined, session: string | null, fallback: string) {
  return session && draft?.submitted ? "" : draft?.text ?? fallback;
}

/** 只有当前仍在同一份已核验清单上才允许修改上轮输入，修改后仍需重新预览。 */
export function editableTemplate(pick?: KnowledgePick, currentRevision?: string) {
  return currentRevision && pick?.revision === currentRevision ? pick.template : undefined;
}

/** 本地气泡与服务端渲染规则一致，恢复的历史轮次直接使用服务端已合成的正文。 */
export function questionText(supplement: string, template?: TemplateSelection) {
  return template ? mergeQuestion(template.preview, supplement.trim() ? supplement : "") : supplement;
}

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

/** 清单由工作区注入，知识区不持有登录模块的状态。 */
export type InventoryAccess = {
  inventory: ReturnType<typeof import("@/app/cloud/desktop-cloud-sync").readManagedInventory>;
  refresh: () => Promise<void>;
};
