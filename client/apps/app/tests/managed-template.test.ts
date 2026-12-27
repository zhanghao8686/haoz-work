import { expect, test } from "bun:test";
import { renderTemplate, templateDetail } from "@openwork/types/den/managed-resources";
import { resourceBindings, safeDraft, type KnowledgePick } from "../src/react-app/domains/session/knowledge/knowledge-selection";

const template = {
  id: "res_A", kind: "template", name: "凭证核对", version: "1.1", revision: "2", description: "核对", example: "",
  content: "{{日期}} 到 {{城市}}，带了 {{票据}}，目的地 {{城市}}",
  variables: [
    { key: "日期", label: "出行日期", type: "date", required: true },
    { key: "城市", label: "城市", type: "text", required: true },
    { key: "票据", label: "票据", type: "select", options: ["行程单", "发票"], defaultValue: "发票", required: true },
  ],
};

test("按版本预览只替换一遍，不把变量里的模板符号解释为指令", () => {
  const detail = templateDetail.parse(template);
  expect(templateDetail.safeParse({ ...template, content: "{标注} " + template.content }).success).toBe(true);
  const variables = { 日期: "2024-02-29", 城市: "{{票据}}" };
  expect(renderTemplate(detail, variables)).toEqual({
    values: { ...variables, 票据: "发票" }, preview: "2024-02-29 到 {{票据}}，带了 发票，目的地 {{票据}}",
  });
  for (const values of [{}, { ...variables, 日期: "2026-02-29" }, { ...variables, 票据: "其他" },
    { ...variables, 城市: " " }, { ...variables, 城市: "甲".repeat(2001) }, { ...variables, extra: "多余" }]) {
    expect(() => renderTemplate(detail, values)).toThrow();
  }
  for (const content of ["{{日期}}", "{{用户.密钥}}", "{{日期}} {{城市}} {{票据}} {{未知}}", "{{{日期}}} {{城市}} {{票据}}"]) {
    expect(templateDetail.safeParse({ ...template, content }).success).toBe(false);
  }
});

test("首次提交、排队仅发绑定与变量，失效后不保留企业表单", () => {
  const values = { 城市: "城市 A", 日期: "2026-12-12", 票据: "发票" };
  const pick: KnowledgePick = { scope: { mode: "none" }, label: "", draftText: "", revision: "inv_1",
    template: { id: template.id, revision: "2", name: template.name, version: "1.1", values, preview: "内存预览" },
    skill: { id: "res_B", revision: "3", name: "仅选择技能", version: "2" } };
  expect(resourceBindings(pick)).toEqual({ template: { id: "res_A", revision: "2", values }, skill: { id: "res_B", revision: "3" } });
  expect(resourceBindings({ ...pick, skill: undefined, template: undefined })).toEqual({});
  expect(safeDraft({ text: "补充", selected: pick }, "inv_2")).toEqual({ text: "补充", locked: true });
});
