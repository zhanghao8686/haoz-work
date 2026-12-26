/**
 * 企业 AI 工作台（Haoz Work）运营后台 API 封装
 */
import { getRequest, postRequest, request } from '/@/lib/axios';

export const openworkAdminApi = {
  // ========== 组织与成员管理 ==========
  listOrgs: (keyword?: string) => getRequest('/admin/openwork/den/org/list', keyword ? { keyword } : undefined),
  createOrg: (form: Record<string, any>) => postRequest('/admin/openwork/den/org/create', form),
  updateOrg: (form: Record<string, any>) => postRequest('/admin/openwork/den/org/update', form),
  listMembers: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/members`),
  inviteMember: (orgId: string, form: { email: string; role: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/members/invite`, form),
  updateMemberRole: (orgId: string, form: { userId: string; role: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/members/role`, form),
  resetMemberPassword: (orgId: string, form: { userId: string; newPassword: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/members/reset-password`, form),
  revokeMember: (orgId: string, userId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/members/revoke`, { userId }),

  // ========== 桌面安全策略、受管资源与审计日志 ==========
  listPolicyVersions: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/policy/versions`),
  publishPolicy: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/policy/publish`, form),
  resourceContext: () => getRequest('/admin/openwork/den/resources/context', undefined),
  listResources: (orgId: string, query: Record<string, string | number>) =>
    getRequest(`/admin/openwork/den/org/${orgId}/resources`, { ...query, view: 'manage' }),
  resourceDetail: (orgId: string, id: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/resources/${encodeURIComponent(id)}`, undefined),
  upsertResource: (orgId: string, form: Record<string, unknown>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/resources/upsert`, form),
  previewResource: (orgId: string, form: Record<string, unknown>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/resources/preview`, form),
  effectiveAccess: (orgId: string, kind: string, id: string, pageNum: number, pageSize: number) =>
    getRequest(`/admin/openwork/den/org/${orgId}/resources/effective-access`, { kind, id, pageNum, pageSize }),
  auditContext: () => getRequest('/admin/openwork/den/audit-logs/context'),
  listAuditLogs: (orgId: string, limit = 50, filter?: Record<string, string>) =>
    getRequest(`/admin/openwork/den/org/${orgId}/audit-logs`, { ...filter, limit }),
  inspectTurn: (orgId: string, id: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/audit-logs/turns/${encodeURIComponent(id)}`),

  // ========== 企业受管 MCP 连接 ==========
  listMcpConnections: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/mcp-connections`),
  listMcpPresets: () => getRequest('/admin/openwork/den/mcp-connections/presets'),
  saveMcpConnection: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/mcp-connections/save`, form),
  discoverMcp: (endpointUrl: string) =>
    postRequest('/admin/openwork/den/mcp-connections/discover', { endpointUrl }),
  checkMcpConnection: (orgId: string, connectionId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/mcp-connections/${connectionId}/check`, {}),
  saveMcpSharedCredential: (orgId: string, connectionId: string, apiKey: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/mcp-connections/${connectionId}/shared-credential`, { apiKey }),

  // ========== 企业插件与内部市场 ==========
  listMarketplaces: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/marketplaces`),
  saveMarketplace: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/marketplaces/save`, form),
  listPlugins: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/plugins`),
  savePlugin: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/plugins/save`, form),
  updatePluginStatus: (orgId: string, pluginId: string, status: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/plugins/${pluginId}/status?status=${status}`, {}),
  grantPluginAccess: (orgId: string, pluginId: string, form: { subjectType: string; subjectId: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/plugins/${pluginId}/access/grant`, form),
  revokePluginAccess: (orgId: string, pluginId: string, grantId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/plugins/${pluginId}/access/${grantId}/revoke`, {}),

  // ========== SSO 单点登录与工具审批 ==========
  listSsoProviders: (orgId: string) => getRequest(`/admin/openwork/den/org/${orgId}/sso/providers`),
  saveSsoProvider: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/sso/providers/save`, form),
  listToolApprovals: (orgId: string, status?: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/tool-approvals`, status ? { status } : undefined),
  decideToolApproval: (orgId: string, approvalId: string, form: { decision: string; note?: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/tool-approvals/${approvalId}/decision`, form),

  // ========== 企业终端设备管理 ==========
  listOrgDevices: (orgId: string, params?: { keyword?: string; status?: string; userId?: string }) =>
    getRequest(`/admin/openwork/den/org/${orgId}/devices`, params),
  getOrgDeviceDetail: (orgId: string, deviceId: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/devices/${deviceId}`),
  disconnectOrgDevice: (orgId: string, deviceId: string, reason?: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/devices/${deviceId}/disconnect`, { reason }),
  restoreOrgDevice: (orgId: string, deviceId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/devices/${deviceId}/restore`, {}),
  removeOrgDevice: (orgId: string, deviceId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/devices/${deviceId}/remove`, {}),
  pingOrgDevice: (orgId: string, deviceId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/devices/${deviceId}/ping`, {}),
  getOrgDevicePolicy: (orgId: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/devices/policy`),
  saveOrgDevicePolicy: (orgId: string, maxRemoteAccessMode: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/devices/policy`, { maxRemoteAccessMode }),

  // ========== AI 模型网关与目录 ==========
  listProviders: (orgId: string) => getRequest(`/admin/openwork/gateway/org/${orgId}/providers`),
  createProvider: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/providers/create`, form),
  testProviderConnectivity: (orgId: string, providerId: string) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/providers/${providerId}/test`, {}),
  discoverUpstreamModels: (orgId: string, providerId: string) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/providers/${providerId}/discover-models`, {}),
  batchAddModels: (orgId: string, providerId: string, models: Array<Record<string, any>>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/providers/${providerId}/models/batch-add`, models),
  addModel: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/models/add`, form),
  listModelAccess: (orgId: string, modelId: string) =>
    getRequest(`/admin/openwork/gateway/org/${orgId}/models/${modelId}/access`),
  replaceModelAccess: (orgId: string, modelId: string, rules: Array<Record<string, any>>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/models/${modelId}/access`, rules),
  listModelRoutes: (orgId: string, gatewayModelAlias: string) =>
    getRequest(`/admin/openwork/gateway/org/${orgId}/routes`, { gatewayModelAlias }),
  replaceModelRoutes: (orgId: string, gatewayModelAlias: string, routes: Array<Record<string, any>>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/routes?gatewayModelAlias=${encodeURIComponent(gatewayModelAlias)}`, routes),
  rotateMasterKey: () => postRequest('/admin/openwork/gateway/ops/rotate-master-key', {}),

  // ========== 额度策略、用量汇总与提额审批 ==========
  getOrgDefaultQuota: (orgId: string) =>
    getRequest(`/admin/openwork/gateway/org/${orgId}/quota/org-default`),
  saveOrgDefaultQuota: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/quota/org-default`, form),
  saveMemberQuota: (orgId: string, userId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/quota/member/${userId}`, form),
  usageContext: () => getRequest('/admin/openwork/gateway/usage/context'),
  getOrgUsageSummary: (orgId: string, days = 7, filters: Record<string, string> = {}) =>
    getRequest(`/admin/openwork/gateway/org/${orgId}/usage/summary`, { ...filters, days }),
  reconcileUsage: (orgId: string, requestId: string, receipt: Record<string, unknown>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/usage/${encodeURIComponent(requestId)}/reconcile`, receipt),
  listResetRequests: (orgId: string, status?: string) =>
    getRequest(`/admin/openwork/gateway/org/${orgId}/reset-requests`, status ? { status } : undefined),
  reviewResetRequest: (orgId: string, requestId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/gateway/org/${orgId}/reset-requests/${requestId}/review`, form),

  // ========== 权限感知企业知识库（Phase 1） ==========
  kbContext: () => getRequest('/admin/openwork/den/kbs/context'),
  previewKbAccess: (orgId: string, id: string, form: Record<string, unknown>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/resources/preview`, { ...form, kind: 'kb', mode: 'access', id }),
  listKbs: (orgId: string, params?: { keyword?: string; visibility?: string }) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kbs`, params),
  createKb: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs`, form),
  updateKb: (orgId: string, kbId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/update`, form),
  deleteKb: (orgId: string, kbId: string, expectedRevision: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/delete`, { expectedRevision }),
  listKbDocuments: (orgId: string, kbId: string, params?: { keyword?: string; status?: string }) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents`, params),
  previewKbChunks: (orgId: string, kbId: string, formData: FormData) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/preview-chunks`, formData),
  uploadKbDocument: (orgId: string, kbId: string, formData: FormData) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/upload`, formData),
  uploadKbDocumentAsync: (orgId: string, kbId: string, formData: FormData) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/upload-async`, formData),
  uploadKbDocumentsBatch: (orgId: string, kbId: string, formData: FormData) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/upload-batch`, formData),
  retryKbDocument: (orgId: string, kbId: string, docId: string, expectedRevision: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/${docId}/retry?expectedRevision=${encodeURIComponent(expectedRevision)}`, {}),
  kbSource: (orgId: string, kbId: string, docId: string, chunkId: string, sourceVersion: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/${docId}/source`, { chunkId, sourceVersion }),
  deleteKbDocument: (orgId: string, kbId: string, docId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/${docId}/delete`, {}),
  listKbChunks: (orgId: string, kbId: string, docId: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/${docId}/chunks`),
  addManualKbChunk: (orgId: string, kbId: string, docId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/documents/${docId}/chunks`, form),
  updateKbChunk: (orgId: string, kbId: string, chunkId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/chunks/${chunkId}/update`, form),
  deleteKbChunk: (orgId: string, kbId: string, chunkId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/chunks/${chunkId}/delete`, {}),
  reindexKb: (orgId: string, kbId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kbs/${kbId}/reindex`, {}),
  hitTestKb: (orgId: string, data: { query: string; kbIds: string[]; topK: number; mode: string }, signal: AbortSignal) =>
    request({ url: `/admin/openwork/den/org/${orgId}/kbs/hit-test`, method: 'post', data, signal, timeout: 10000 }),

  // ========== 4 层语义图谱与企业指标库（Phase 2） ==========
  getKbGraph: (orgId: string, kbId: string, params?: { keyword?: string; maxHops?: number }) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}`, params),
  extractKbGraph: (orgId: string, kbId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}/extract`, {}),
  createKbGraphNode: (orgId: string, kbId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}/nodes`, form),
  deleteKbGraphNode: (orgId: string, kbId: string, nodeId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}/nodes/${nodeId}/delete`, {}),
  createKbGraphEdge: (orgId: string, kbId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}/edges`, form),
  deleteKbGraphEdge: (orgId: string, kbId: string, edgeId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-graph/${kbId}/edges/${edgeId}/delete`, {}),
  listKbMetrics: (orgId: string, params?: { kbId?: string; status?: string; keyword?: string }) =>
    getRequest(`/admin/openwork/den/org/${orgId}/kb-metrics`, params),
  createKbMetric: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-metrics`, form),
  updateKbMetric: (orgId: string, metricId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-metrics/${metricId}/update`, form),
  updateKbMetricStatus: (orgId: string, metricId: string, status: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-metrics/${metricId}/status`, { status }),
  deleteKbMetric: (orgId: string, metricId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/kb-metrics/${metricId}/delete`, {}),

  // ========== 受控只读数据源与智能问数 ChatBI（Phase 3） ==========
  listBiDatasources: (orgId: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/bi/datasources`),
  createBiDatasource: (orgId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources`, form),
  updateBiDatasource: (orgId: string, dsId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/update`, form),
  deleteBiDatasource: (orgId: string, dsId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/delete`, {}),
  syncBiSchema: (orgId: string, dsId: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/sync-schema`, {}),
  saveBiAllowedTables: (orgId: string, dsId: string, allowedTables: string[]) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/allowed-tables`, { allowedTables }),
  saveBiSensitiveColumns: (orgId: string, dsId: string, sensitiveColumns: string[]) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/sensitive-columns`, { sensitiveColumns }),
  listBiGoldenSql: (orgId: string, dsId: string, keyword?: string) =>
    getRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/golden-sql`, keyword ? { keyword } : undefined),
  createBiGoldenSql: (orgId: string, dsId: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/datasources/${dsId}/golden-sql`, form),
  updateBiGoldenSql: (orgId: string, id: string, form: Record<string, any>) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/golden-sql/${id}/update`, form),
  deleteBiGoldenSql: (orgId: string, id: string) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/golden-sql/${id}/delete`, {}),
  queryBi: (orgId: string, form: { datasourceId: string; question: string; history?: Array<Record<string, any>> }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/query`, form),
  executeBiManualSql: (orgId: string, form: { datasourceId: string; sql: string; question?: string }) =>
    postRequest(`/admin/openwork/den/org/${orgId}/bi/execute-sql`, form),
  listBiLogs: (orgId: string, limit = 30) =>
    getRequest(`/admin/openwork/den/org/${orgId}/bi/logs`, { limit }),
};
