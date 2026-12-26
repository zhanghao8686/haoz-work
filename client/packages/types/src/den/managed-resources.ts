import { z } from "zod";

const identifier = z.string().regex(/^[\p{Script=Han}A-Za-z0-9_]{1,128}$/u);
const option = z.string().trim().min(1).max(2000);
const field = z.strictObject({
  key: identifier,
  label: z.string().trim().min(1).max(128),
  type: z.enum(["text", "date", "select"]),
  required: z.boolean(),
  options: z.array(option).max(50).optional(),
  defaultValue: z.string().max(2000).optional(),
});
type Variable = z.infer<typeof field>;

/** 只接受真实日历日、已发布选项及长度范围内的纯文本。 */
function validValue(variable: Variable, value: string) {
  if (value.length > 2000) return false;
  if (variable.type === "date") return z.iso.date().safeParse(value).success && !value.startsWith("0000");
  return variable.type !== "select" || variable.options?.includes(value);
}

const variables = z.array(field.refine(item => {
  const options = item.options ?? [];
  return (item.type === "select" ? options.length > 0 && new Set(options).size === options.length : !options.length)
    && (!item.defaultValue || validValue(item, item.defaultValue));
})).max(20).refine(items => new Set(items.map(item => item.key)).size === items.length);

export const usedResource = z.object({
  id: z.string().regex(/^[\w:-]{1,128}$/),
  name: z.string().trim().min(1).max(128),
  version: z.string().trim().min(1).max(32),
  revision: z.string().regex(/^[1-9]\d{0,18}$/),
});
const metadata = z.strictObject({
  ...usedResource.shape, description: z.string().max(500), example: z.string().max(8000),
});
const template = metadata.extend({ kind: z.literal("template"), resourceType: z.literal("prompt").optional(), variables });
const instruction = metadata.extend({ kind: z.literal("instruction"), resourceType: z.literal("prompt").optional() });
const skill = metadata.extend({ kind: z.literal("skill"), resourceType: z.literal("skill").optional() });
export const promptSummary = z.discriminatedUnion("kind", [template, instruction]);
export const skillSummary = skill;

const placeholder = /\{\{([\p{Script=Han}A-Za-z0-9_]{1,128})\}\}/gu;
export const templateDetail = template.extend({ content: z.string().min(1).max(8000) }).refine(data => {
  const names = new Set([...data.content.matchAll(placeholder)].map(match => match[1]));
  // 与 Java 的校验一致，允许普通单花括号，拒绝嵌套占位符和不成对的双花括号。
  const literals = data.content.split(placeholder).filter((_, index) => index % 2 === 0);
  return !literals.some(text => /\{\{|\}\}|\{$|^\}/.test(text)) && names.size === data.variables.length
    && data.variables.every(variable => names.has(variable.key));
});
const skillDetail = skill.extend({
  body: z.string().min(1).max(65536), steps: z.array(z.string().min(1)).min(1),
});
export const managedDetail = z.discriminatedUnion("kind", [templateDetail, skillDetail]);
export type ManagedDetail = z.infer<typeof managedDetail>;
export type ManagedSummary = z.infer<typeof template> | z.infer<typeof skill>;
export type UsedResource = z.infer<typeof usedResource>;
export type TemplateSelection = UsedResource & { values: Record<string, string>; preview: string };

/** 仅做本地预览；回调替换不会递归解释变量内的花括号或替换符。 */
export function renderTemplate(detail: z.infer<typeof templateDetail>, input: Record<string, string>) {
  if (Object.keys(input).some(key => !detail.variables.some(item => item.key === key))) {
    throw new Error("模板字段已变更，请重新选择。");
  }
  const values = Object.fromEntries(detail.variables.map(variable => {
    const { key, label } = variable;
    const raw = Object.hasOwn(input, key) ? input[key] : variable.defaultValue ?? "";
    if (raw.length > 2000 || raw.includes("\0")) throw new Error(`请检查${label}的格式或长度。`);
    const value = raw.trim();
    if (!value && variable.required) throw new Error(`请填写${label}。`);
    if (value && !validValue(variable, value)) throw new Error(`请检查${label}的格式或长度。`);
    return [key, value];
  }));
  const preview = detail.content.replace(placeholder, (_, key: string) => values[key]);
  if (!preview.trim() || preview.length > 16000) throw new Error("预览不能为空或超过 16000 字，请调整填写内容。");
  return { values, preview };
}
