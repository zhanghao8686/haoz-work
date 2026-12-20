import { expect, test } from "bun:test";
import { knowledgeSelection } from "../src/react-app/domains/knowledge/knowledge-selection";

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
