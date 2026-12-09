/**
 * 模型任务遥测上报（纯 MIT 商用版已禁用官方遥测）。
 */
export function observeModelsTaskEvent(_workspaceId: string, _event: { type: string; properties?: unknown }): void {
  // no-op: 纯 MIT 发行版不向官方遥测端点上报数据
}
