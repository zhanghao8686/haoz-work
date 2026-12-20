<template>
  <div class="usage-attempts">
    <form class="filters" @submit.prevent="query">
      <a-input v-model:value="filters.turnId" placeholder="运行号" aria-label="运行号" allow-clear :maxlength="40" />
      <a-input v-model:value="filters.requestId" placeholder="请求号" aria-label="请求号" allow-clear :maxlength="64" />
      <a-select v-model:value="filters.usagePurpose" aria-label="调用用途" @change="query">
        <a-select-option value="">全部用途</a-select-option>
        <a-select-option v-for="(label, key) in purposeLabels" :key="key" :value="key">{{ label }}</a-select-option>
      </a-select>
      <a-select v-model:value="filters.attemptState" aria-label="调用状态" @change="query">
        <a-select-option value="">全部状态</a-select-option>
        <a-select-option v-for="(label, key) in attemptLabels" :key="key" :value="key">{{ label }}</a-select-option>
      </a-select>
      <a-button type="primary" html-type="submit" :loading="loading"><SearchOutlined />查询</a-button>
      <a-button @click="reset">重置</a-button>
    </form>
    <a-alert v-if="more" message="仅列出最近 100 条匹配记录，导出范围与列表一致" type="info" />
    <a-table size="small" :loading="loading" :columns="columns" :data-source="rows" row-key="requestId"
      table-layout="fixed" :pagination="{ pageSize: 12, showSizeChanger: false, hideOnSinglePage: true }"
      :locale="{ emptyText: loading ? '正在查询' : '暂无匹配的调用' }">
      <template #bodyCell="{ record, column }">
        <template v-if="column.key === 'run'">
          <span class="clip" :title="record.turnId || record.requestId">{{ record.turnId || record.requestId }}</span>
          <small>{{ record.createTime }}</small>
        </template>
        <template v-if="column.key === 'model'">
          <span class="clip">{{ record.modelDisplayName }}</span>
          <small class="clip">{{ members[record.userId] || record.userId }}</small>
        </template>
        <template v-if="column.key === 'purpose'">
          {{ purposeLabels[record.usagePurpose] || record.usagePurpose }}
          <small class="clip compact-model">{{ record.upstreamModelName }}</small>
        </template>
        <template v-if="column.key === 'state'">
          <a-tag :color="record.attemptState === 'unknown' ? 'orange' : record.attemptState === 'settled' ? 'green' : 'default'">
            {{ attemptLabels[record.attemptState] }}
          </a-tag>
        </template>
        <template v-if="column.key === 'tokens'">{{ tokens(record) }}</template>
        <template v-if="column.key === 'cost'">
          <span>{{ costLabels[record.costState] }}</span>
          <small v-if="record.settledCost != null || record.estimatedCost != null">{{ money(record.settledCost ?? record.estimatedCost) }}</small>
        </template>
        <a-button v-if="column.key === 'action'" size="small" type="link" @click="inspect(record)">详情</a-button>
      </template>
    </a-table>
    <a-drawer :open="!!current" title="调用详情" width="min(480px, 100vw)" :closable="!saving"
      :mask-closable="!saving" :keyboard="!saving" @close="close">
      <template v-if="current">
        <dl class="details">
          <dt>运行号</dt><dd>{{ current.turnId || '无关联轮次' }}</dd>
          <dt>请求号</dt><dd>{{ current.requestId }}</dd>
          <dt>发起人</dt><dd>{{ members[current.userId] || current.userId }}</dd>
          <dt>时间</dt><dd>{{ current.createTime }}</dd>
          <dt>用途</dt><dd>{{ purposeLabels[current.usagePurpose] || current.usagePurpose }}</dd>
          <dt>实际模型</dt><dd>{{ current.upstreamModelName }} · {{ current.providerName }}</dd>
          <dt>调用状态</dt><dd>{{ attemptLabels[current.attemptState] }} · {{ current.httpStatus || '无响应码' }} · {{ current.latencyMs }} ms</dd>
          <dt>输入 / 输出</dt><dd>{{ tokens(current) }}</dd>
          <dt>预占上限</dt><dd>{{ current.reservedTokens ?? '未知' }} Tokens · 金额 {{ money(current.reservedCost) }}</dd>
          <dt>费用状态</dt><dd>{{ costLabels[current.costState] }}</dd>
          <dt>估算金额</dt><dd>{{ money(current.estimatedCost) }}</dd>
          <dt>已对账金额</dt><dd>{{ money(current.settledCost) }}</dd>
        </dl>
        <a-form v-if="canReconcile && current.reviewable" layout="vertical" :model="receipt" :disabled="saving">
          <a-divider orientation="left">核对费用</a-divider>
          <a-form-item label="供应商最终结果" required>
            <a-radio-group v-model:value="receipt.result">
              <a-radio value="charged">确认收费</a-radio><a-radio value="free">确认未收费</a-radio>
            </a-radio-group>
          </a-form-item>
          <a-form-item label="凭证引用号" required extra="BILL-、INV- 或 REF- 编号">
            <a-input v-model:value="receipt.settlementRef" placeholder="凭证引用号" :maxlength="116" />
          </a-form-item>
          <a-form-item v-if="receipt.result === 'charged'" label="实际金额（原计价单位）" required>
            <a-input-number v-model:value="receipt.settledCost" placeholder="实际金额" :min="0.000001" :max="999999.999999" :precision="6" />
          </a-form-item>
          <a-form-item label="供应商实测用量" :required="receipt.result === 'charged'">
            <div class="pair">
              <a-input-number v-model:value="receipt.promptTokens" placeholder="输入用量" :min="0" :max="2147483647" :precision="0" />
              <a-input-number v-model:value="receipt.completionTokens" placeholder="输出用量" :min="0" :max="2147483647" :precision="0" />
            </div>
          </a-form-item>
          <a-alert v-if="error" :message="error" type="error" show-icon />
          <a-space>
            <a-button @click="close">取消</a-button>
            <a-popconfirm :title="receipt.result === 'free' ? '确认没有收费并释放占用？' : `按实际金额 ${money(receipt.settledCost)} 结算？`"
              ok-text="确认核对" cancel-text="取消" :disabled="!ready || saving" @confirm="save">
              <a-button type="primary" :disabled="!ready" :loading="saving">核对费用</a-button>
            </a-popconfirm>
          </a-space>
        </a-form>
      </template>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
  import { computed, reactive, ref, watch } from 'vue';
  import { SearchOutlined } from '@ant-design/icons-vue';
  import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';
  import { attemptLabels, costLabels, purposeLabels, money } from './usage-record';

  const props = defineProps<{
    org: string; rows: any[]; members: Record<string, string>; loading: boolean; more?: boolean; canReconcile?: boolean;
  }>();
  const emit = defineEmits<{ search: [filters: Record<string, string>]; refresh: [] }>();
  const columns = [
    { title: '运行号 / 时间', key: 'run', responsive: ['sm'] },
    { title: '模型 / 发起人', key: 'model', responsive: ['lg'] },
    { title: '用途', key: 'purpose' },
    { title: '调用状态', key: 'state', width: 88 },
    { title: '输入 / 输出', key: 'tokens', responsive: ['xl'] },
    { title: '费用', key: 'cost', responsive: ['sm'] },
    { title: '操作', key: 'action', width: 65 },
  ];
  const blank = { turnId: '', requestId: '', usagePurpose: '', attemptState: '' };
  const filters = reactive({ ...blank });
  const current = ref<any>();
  const saving = ref(false);
  const error = ref('');
  const receipt = reactive<{ result: string; settlementRef: string; settledCost?: number; promptTokens?: number; completionTokens?: number }>({
    result: 'charged', settlementRef: '',
  });
  const ready = computed(() => {
    const { settlementRef, promptTokens: input, completionTokens: output, result, settledCost } = receipt;
    if (!/^(BILL|REF|INV)-[A-Za-z0-9][A-Za-z0-9._-]{0,110}$/.test(settlementRef.trim())) return false;
    const measured = input != null && output != null;
    return result === 'free' ? measured || (input == null && output == null) : measured && Number(settledCost) > 0;
  });

  /** 未计量的调用没有可显示的输入、输出。 */
  function tokens(row: any) {
    return row.promptTokens == null || row.completionTokens == null ? '未知' : `${row.promptTokens} / ${row.completionTokens}`;
  }

  function query() {
    emit('search', { ...filters, turnId: filters.turnId.trim(), requestId: filters.requestId.trim() });
  }

  function reset() {
    Object.assign(filters, blank);
    query();
  }

  function inspect(row: any) {
    current.value = row;
    error.value = '';
    Object.assign(receipt, { result: 'charged', settlementRef: '', settledCost: undefined, promptTokens: undefined, completionTokens: undefined });
  }

  function close() {
    if (!saving.value) current.value = undefined;
  }

  /** 保留失败输入，确认成功后重新读原记录。 */
  async function save() {
    if (!current.value?.reviewable || !props.canReconcile || saving.value || !ready.value) return;
    const target = current.value;
    saving.value = true;
    error.value = '';
    try {
      await openworkAdminApi.reconcileUsage(props.org, target.requestId, {
        ...receipt, expectedState: target.attemptState, settlementRef: receipt.settlementRef.trim(),
        settledCost: receipt.result === 'free' ? undefined : receipt.settledCost,
      });
      current.value = undefined;
      emit('refresh');
    } catch {
      error.value = '核对未完成，请核实后重试';
    } finally {
      saving.value = false;
    }
  }

  watch(() => props.loading, (busy) => { if (busy) current.value = undefined; });
</script>

<style scoped lang="less">
  .filters { display: flex; gap: 8px; flex-wrap: wrap; margin: 0 0 16px; }
  .filters > :is(.ant-input-affix-wrapper, .ant-select) { flex: 1 1 148px; min-width: 0; max-width: 230px; }
  .usage-attempts :deep(.ant-table-cell) { overflow-wrap: anywhere; padding: 12px; }
  .clip, small { display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
  small, dt { color: var(--hw-text-muted); font-size: 12px; }
  @media (min-width: 992px) { .compact-model { display: none; } }
  .details { display: grid; grid-template-columns: 82px minmax(0, 1fr); gap: 10px; }
  dd { margin: 0; overflow-wrap: anywhere; }
  .pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .ant-input-number { width: 100%; }
  .ant-alert { margin-bottom: 12px; }
  @media (max-width: 576px) {
    .filters > :is(.ant-input-affix-wrapper, .ant-select) { flex: 1 1 44%; max-width: none; }
    .usage-attempts :deep(.ant-table-cell) { padding-inline: 5px; }
  }
</style>
