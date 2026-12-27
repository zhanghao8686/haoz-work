import { expect, test } from "bun:test";
import { editableTemplate, knowledgeEditorText, questionText, knowledgeSelection, knowledgeOwner, mergeQuestion, safeDraft } from "../src/react-app/domains/session/knowledge/knowledge-selection";

test("首轮创建会话时只交接发送内容，新编辑器不能回填已发送的提问", () => {
  const held = { text: "员工问题", submitted: "message-1" };
  expect(knowledgeEditorText(held, null, "")).toBe("员工问题");
  expect(knowledgeEditorText(held, "session-1", "旧草稿")).toBe("");
  expect(knowledgeEditorText({ text: "员工问题" }, "session-1", "")).toBe("员工问题");
  expect(knowledgeEditorText(undefined, "session-1", "待合并")).toBe("待合并");
  expect(knowledgeEditorText({ text: "" }, "session-1", "旧草稿")).toBe("");
});

test("按真实库和文件编号带入，搜索内容不是自动生成的用户问题", () => {
  const kb = "9223372036854775805";
  const doc = { id: "9223372036854775806", kbId: kb };
  expect(knowledgeSelection(kb, doc)).toEqual({
    scope: { mode: "documents", kbIds: [kb], documentIds: [doc.id] }, draftText: "",
  });
  expect(knowledgeSelection(kb)).toEqual({ scope: { mode: "kbs", kbIds: [kb] }, draftText: "" });
  expect(() => knowledgeSelection("1", doc)).toThrow();
  expect(() => knowledgeSelection("")).toThrow();
  expect(() => knowledgeSelection("9223372036854775808")).toThrow();
});

test("账号、组织、工作区和会话任意一项改变时不能沿用原草稿", () => {
  const owner = knowledgeOwner("account", "org", "ws", "session");
  expect(new Set([owner, knowledgeOwner("other", "org", "ws", "session"), knowledgeOwner("account", "other", "ws", "session"),
    knowledgeOwner("account","org","other","session"), knowledgeOwner("account","org","ws","draft")]).size).toBe(5);
  expect(knowledgeOwner("", "org", "ws", "session")).toBeNull();
  expect(mergeQuestion("已有草稿", "")).toBe("已有草稿");
  expect(mergeQuestion("已有草稿", "选中问题")).toBe("已有草稿\n选中问题");
});

test("离线和版本变化只保留未提交输入，不能保留题名、排队或自动提交意图", () => {
  const selected = { ...knowledgeSelection("1"), label: "内部制度", revision: "old", context: "ctx" };
  const draft = { text: "尚未提交", selected };
  expect(safeDraft(draft, "old")).toBe(draft);
  expect(safeDraft(draft)).toEqual({ text: "尚未提交", locked: true });
  expect(safeDraft(draft, "new")).toEqual({ text: "尚未提交", locked: true });
  expect(safeDraft({ ...draft, submitted: "id" })).toEqual({ text: "", locked: true });
  expect(safeDraft({ text: "", pending: selected })).toBeUndefined();
  expect(safeDraft({ text: "", selected })).toEqual({ text: "", locked: true });
});

test("模板修改只恢复本轮同一修订的输入，断线核对优先展示服务端文本", () => {
  const template = { id: "res_t", name: "核对", revision: "1", version: "1", values: { 城市: "甲" }, preview: "核对甲" };
  const pick = { ...knowledgeSelection("1"), label: "制度", revision: "inv_a", template };
  expect(editableTemplate(pick, "inv_a")).toBe(template);
  expect(editableTemplate(pick, "inv_b")).toBeUndefined();
  expect(editableTemplate(pick, undefined)).toBeUndefined();
  expect(questionText("补充说明", template)).toBe("核对甲\n补充说明");
  expect(questionText("核对甲\n补充说明")).toBe("核对甲\n补充说明");
});
