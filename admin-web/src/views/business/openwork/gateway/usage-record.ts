export const attemptLabels: Record<string, string> = {
  reserved: '已预占', unknown: '待核实', settled: '已结算', released: '已释放',
};
export const costLabels: Record<string, string> = {
  unverified: '未核实', unpriced: '未定价', unmetered: '未计量', estimated: '估算', reconciled: '已对账', confirmed_free: '确认免费',
};
export const purposeLabels: Record<string, string> = {
  external: '外部调用', answer: '知识回答', ingest_embed: '入库向量化', query_embed: '查询向量化',
  admin_embed: '后台试跑向量化', rerank: '检索重排', admin_rerank: '后台试跑重排', ingest_qa: '问答提取', graph: '图谱提取',
};

/** 维持原计价单位和账本精度，缺失金额不补零。 */
export function money(value: number | null | undefined) {
  return value == null ? '未知' : Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 6 });
}
