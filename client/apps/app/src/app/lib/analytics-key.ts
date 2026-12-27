/** 不管构建模式如何，只使用部署方显式配置的遥测项目。 */
export function resolvePosthogKey(raw: unknown): string {
  return typeof raw === "string" ? raw.trim() : "";
}
