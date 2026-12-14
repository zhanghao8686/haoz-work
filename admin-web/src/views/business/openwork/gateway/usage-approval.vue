<!--
  * Haoz Work 企业用量看板与额度治理（参考 DeepSeek 开放平台用量信息层次）
  * 支持可读模型名解析、CNY/USD 币种切换、ECharts 每日趋势主图、按模型双图拆解与 CSV 导出
-->
<template>
  <div class="usage-dashboard">
    <!-- 顶部标题 -->
    <div class="usage-header">
      <div>
        <h1 class="usage-title">用量信息与额度治理</h1>
        <p class="usage-subtitle">所有日期均按 GMT+8（北京时间）统计 · 自动解析可读模型目录名称</p>
      </div>
      <div class="header-right">
        <a-segmented v-model:value="currency" :options="currencyOptions" />
        <a-button :loading="loading" @click="loadAll">刷新数据</a-button>
        <a-button type="primary" :disabled="!filteredRecords.length" @click="exportCsv">导出 CSV</a-button>
      </div>
    </div>

    <!-- 顶部 2 张组织配额 & 费用大卡（DeepSeek 风格） -->
    <a-row :gutter="[14, 14]">
      <a-col :xs="24" :lg="12">
        <div class="quota-hero-card">
          <div class="hero-top">
            <span class="hero-label">
              组织周期 Token 消耗
              <a-tag color="blue">{{ currentOrgName }}</a-tag>
            </span>
            <a-button size="small" type="primary" @click="activeTab = 'quota'">调整组织配额</a-button>
          </div>
          <div class="hero-main">
            <span class="hero-num">{{ formatInt(displayStats.totalTokens) }}</span>
            <span class="hero-unit">
              / {{ quotaForm.monthlyTokenLimit ? formatInt(quotaForm.monthlyTokenLimit) : '无上限' }} Tokens
            </span>
          </div>
          <a-progress
            :percent="quotaPercent"
            :show-info="false"
            stroke-color="#2563EB"
            size="small"
          />
          <div class="hero-foot">
            <span>输入 {{ formatInt(displayStats.promptTokens) }} · 输出 {{ formatInt(displayStats.completionTokens) }}</span>
            <span>RPM 限流：{{ quotaForm.rpmLimit || 60 }} 次/分</span>
          </div>
        </div>
      </a-col>

      <a-col :xs="24" :lg="12">
        <div class="quota-hero-card">
          <div class="hero-top">
            <span class="hero-label">
              当前周期估算费用
              <a-tag :color="pendingCount > 0 ? 'orange' : 'green'">待审批提额 {{ pendingCount }}</a-tag>
            </span>
            <a-button size="small" @click="activeTab = 'requests'">查看审批队列</a-button>
          </div>
          <div class="hero-main">
            <span class="hero-num">{{ formatMoney(displayStats.costUsd) }}</span>
            <span class="hero-unit">{{ currency }}（{{ days }} 天累计）</span>
          </div>
          <div class="hero-foot" style="margin-top: 12px">
            <span>活跃模型：{{ filteredModelSeries.length }} 个</span>
            <span>请求成功率：{{ displayStats.successRate }}%</span>
          </div>
        </div>
      </a-col>
    </a-row>

    <!-- 筛选条（组织 + 时间 + 模型 + 成员） -->
    <div class="filter-toolbar">
      <a-space wrap :size="10">
        <a-select v-model:value="selectedOrgId" style="width: 240px" placeholder="选择组织" @change="loadAll">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>

        <a-select v-model:value="days" style="width: 120px" @change="loadAll">
          <a-select-option :value="7">近 7 天</a-select-option>
          <a-select-option :value="30">近 30 天</a-select-option>
        </a-select>

        <a-select v-model:value="selectedModel" style="width: 200px" @change="renderAllCharts">
          <a-select-option value="ALL">全部模型</a-select-option>
          <a-select-option v-for="m in modelOptions" :key="m" :value="m">{{ m }}</a-select-option>
        </a-select>

        <a-select v-model:value="selectedUserId" style="width: 210px" @change="renderAllCharts">
          <a-select-option value="ALL">全部成员</a-select-option>
          <a-select-option v-for="u in memberOptions" :key="u.id" :value="u.id">
            {{ u.label }}
          </a-select-option>
        </a-select>

        <a-button
          v-if="selectedModel !== 'ALL' || selectedUserId !== 'ALL'"
          type="link"
          size="small"
          @click="resetFilters"
        >
          清除筛选条件
        </a-button>
      </a-space>
    </div>

    <!-- 4 张区间汇总 KPI 卡片 -->
    <a-row :gutter="[14, 14]">
      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-box">
          <div class="kpi-lbl">消费金额（{{ currency }}）</div>
          <div class="kpi-val">{{ formatMoney(displayStats.costUsd) }}</div>
          <div class="kpi-sub">{{ displayStats.costUsd > 0 ? '按模型目录单价核算' : '未配置模型单价时显示 0' }}</div>
        </div>
      </a-col>
      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-box">
          <div class="kpi-lbl">API 请求次数</div>
          <div class="kpi-val">{{ formatInt(displayStats.requests) }} <small>次</small></div>
          <div class="kpi-sub">成功率 {{ displayStats.successRate }}%</div>
        </div>
      </a-col>
      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-box">
          <div class="kpi-lbl">Tokens 总量</div>
          <div class="kpi-val">{{ formatInt(displayStats.totalTokens) }}</div>
          <div class="kpi-sub">输入 {{ formatInt(displayStats.promptTokens) }} · 输出 {{ formatInt(displayStats.completionTokens) }}</div>
        </div>
      </a-col>
      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-box">
          <div class="kpi-lbl">平均响应耗时</div>
          <div class="kpi-val">{{ formatInt(displayStats.avgLatencyMs) }} <small>ms</small></div>
          <div class="kpi-sub">上游直连推理耗时</div>
        </div>
      </a-col>
    </a-row>

    <!-- 主趋势柱状图（ECharts） -->
    <a-card :bordered="false" class="chart-card">
      <div class="chart-head">
        <div class="chart-title">
          <span>{{ mainChartTitle }}</span>
          <small>{{ mainChartTotalText }}</small>
        </div>
        <a-segmented
          v-model:value="mainMetric"
          :options="metricOptions"
          size="small"
          @change="renderMainChart"
        />
      </div>
      <div ref="mainChartRef" class="main-chart-box" />
    </a-card>

    <!-- 按模型拆分的双图区（DeepSeek 标志性设计：左平滑请求曲线，右输入/输出 Token 堆叠柱图） -->
    <div v-for="(modelItem, idx) in filteredModelSeries" :key="modelItem.modelKey" class="model-block">
      <div class="model-block-head">
        <span class="model-block-name">{{ modelItem.modelName }}</span>
        <a-tag>{{ modelItem.providerName || 'AI Gateway' }}</a-tag>
        <span class="model-block-meta">
          {{ formatInt(modelItem.requests) }} 次请求 · {{ formatInt(modelItem.totalTokens) }} Tokens · 平均 {{ formatInt(modelItem.avgLatencyMs) }} ms
        </span>
      </div>
      <a-row :gutter="[14, 14]">
        <a-col :xs="24" :lg="12">
          <a-card :bordered="false" class="chart-card">
            <div class="chart-head">
              <div class="chart-title">
                <span>API 请求次数</span>
                <small>{{ formatInt(modelItem.requests) }} 次</small>
              </div>
            </div>
            <div :ref="(el) => setModelChartRef(el, idx, 'req')" class="mini-chart-box" />
          </a-card>
        </a-col>
        <a-col :xs="24" :lg="12">
          <a-card :bordered="false" class="chart-card">
            <div class="chart-head">
              <div class="chart-title">
                <span>Tokens 输入 / 输出拆分</span>
                <small>{{ formatInt(modelItem.totalTokens) }}</small>
              </div>
              <div class="legend-inline">
                <span><i class="dot dot-in" />输入</span>
                <span><i class="dot dot-out" />输出</span>
              </div>
            </div>
            <div :ref="(el) => setModelChartRef(el, idx, 'tok')" class="mini-chart-box" />
          </a-card>
        </a-col>
      </a-row>
    </div>

    <!-- 底部三大治理 Tab -->
    <a-card :bordered="false" class="chart-card">
      <a-tabs v-model:active-key="activeTab">
        <a-tab-pane key="records" tab="近期调用明细">
          <a-table
            size="middle"
            :data-source="filteredRecords"
            :columns="recordColumns"
            row-key="requestId"
            :pagination="{ pageSize: 12, showSizeChanger: false }"
          >
            <template #bodyCell="{ record, column }">
              <template v-if="column.key === 'model'">
                <div class="model-cell">
                  <strong>{{ record.modelDisplayName || record.upstreamModelName || record.gatewayModelId }}</strong>
                  <span class="sub-mono">{{ record.providerName || 'AI Gateway' }}</span>
                </div>
              </template>
              <template v-else-if="column.key === 'member'">
                <span>{{ memberLabelMap[record.userId] || record.userId || '-' }}</span>
              </template>
              <template v-else-if="column.key === 'httpStatus'">
                <a-tag :color="record.httpStatus >= 200 && record.httpStatus < 300 ? 'success' : 'error'">
                  {{ record.httpStatus }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'tokens'">
                <span class="mono-num">{{ formatInt(record.promptTokens) }} / {{ formatInt(record.completionTokens) }}</span>
              </template>
              <template v-else-if="column.key === 'cost'">
                <span class="mono-num">{{ formatMoney(record.estimatedCost) }}</span>
              </template>
              <template v-else-if="column.key === 'latencyMs'">
                <span class="mono-num">{{ formatInt(record.latencyMs) }} ms</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="requests" :tab="`员工提额 / 重置审批 (${pendingCount})`">
          <a-table
            size="middle"
            :data-source="resetRequests"
            :columns="resetColumns"
            row-key="id"
            :pagination="false"
          >
            <template #bodyCell="{ text, record, column }">
              <template v-if="column.dataIndex === 'userId'">
                {{ memberLabelMap[text] || text }}
              </template>
              <template v-else-if="column.dataIndex === 'status'">
                <a-tag :color="text === 'pending' ? 'orange' : text === 'approved' ? 'green' : 'red'">
                  {{ text === 'pending' ? '待审批' : text === 'approved' ? '已通过' : '已驳回' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'action'">
                <div class="smart-table-operate" v-if="record.status === 'pending'">
                  <a-button type="link" size="small" @click="openReviewModal(record, true)">通过并清零</a-button>
                  <a-button type="link" danger size="small" @click="openReviewModal(record, false)">驳回</a-button>
                </div>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="quota" tab="组织默认与成员额度配置">
          <a-row :gutter="[24, 16]" style="padding-top: 8px">
            <a-col :xs="24" :lg="12">
              <div class="quota-sub-title">组织默认额度策略（对全体未单独设限的成员生效）</div>
              <a-form :model="quotaForm" :label-col="{ span: 8 }" :wrapper-col="{ span: 14 }">
                <a-form-item label="每日 Token 上限">
                  <a-input-number v-model:value="quotaForm.dailyTokenLimit" :min="0" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每月 Token 上限">
                  <a-input-number v-model:value="quotaForm.monthlyTokenLimit" :min="0" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每日费用上限 ($)">
                  <a-input-number v-model:value="quotaForm.dailyCostLimit" :min="0" :step="1" :precision="2" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每月费用上限 ($)">
                  <a-input-number v-model:value="quotaForm.monthlyCostLimit" :min="0" :step="5" :precision="2" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每分钟请求数 (RPM)">
                  <a-input-number v-model:value="quotaForm.rpmLimit" :min="1" :max="10000" style="width: 100%" />
                </a-form-item>
                <a-form-item :wrapper-col="{ offset: 8, span: 14 }">
                  <a-button type="primary" :disabled="!selectedOrgId" @click="saveOrgQuota">保存组织默认额度</a-button>
                </a-form-item>
              </a-form>
            </a-col>

            <a-col :xs="24" :lg="12">
              <div class="quota-sub-title">成员专属额度覆盖（优先级高于组织默认策略）</div>
              <a-form :model="memberQuotaForm" :label-col="{ span: 8 }" :wrapper-col="{ span: 14 }">
                <a-form-item label="目标成员">
                  <a-select v-model:value="memberQuotaForm.userId" placeholder="选择需要单独设限的成员" style="width: 100%">
                    <a-select-option v-for="u in memberOptions" :key="u.id" :value="u.id">
                      {{ u.label }}
                    </a-select-option>
                  </a-select>
                </a-form-item>
                <a-form-item label="每日 Token 上限">
                  <a-input-number v-model:value="memberQuotaForm.dailyTokenLimit" :min="0" style="width: 100%" placeholder="例如 50000" />
                </a-form-item>
                <a-form-item label="每月 Token 上限">
                  <a-input-number v-model:value="memberQuotaForm.monthlyTokenLimit" :min="0" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每日费用上限 ($)">
                  <a-input-number v-model:value="memberQuotaForm.dailyCostLimit" :min="0" :step="1" :precision="2" style="width: 100%" placeholder="留空表示不限制" />
                </a-form-item>
                <a-form-item label="每分钟请求数 (RPM)">
                  <a-input-number v-model:value="memberQuotaForm.rpmLimit" :min="1" :max="10000" style="width: 100%" />
                </a-form-item>
                <a-form-item :wrapper-col="{ offset: 8, span: 14 }">
                  <a-button type="default" :disabled="!selectedOrgId || !memberQuotaForm.userId" @click="saveMemberQuota">
                    保存成员专属额度
                  </a-button>
                </a-form-item>
              </a-form>
            </a-col>
          </a-row>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <!-- 审批弹窗 -->
    <a-modal v-model:open="reviewModalVisible" :title="reviewForm.approved ? '审批通过提额申请' : '驳回提额申请'" @ok="submitReview">
      <a-form :model="reviewForm" :label-col="{ span: 7 }" :wrapper-col="{ span: 16 }">
        <a-form-item label="审批备注">
          <a-input v-model:value="reviewForm.reviewNote" placeholder="填写审批说明" />
        </a-form-item>
        <a-form-item v-if="reviewForm.approved" label="新每日 Token 上限">
          <a-input-number v-model:value="reviewForm.newDailyTokenLimit" :min="0" style="width: 100%" placeholder="可选，仅清零计数可留空" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
  import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue';
  import { message } from 'ant-design-vue';
  import * as echarts from 'echarts';
  import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';

  const USD_TO_CNY = 7.2;

  const appConfigStore = useAppConfigStore();
  const isDark = computed(() => appConfigStore.darkModeFlag);

  const loading = ref(false);
  const orgList = ref<any[]>([]);
  const memberList = ref<any[]>([]);
  const selectedOrgId = ref('');
  const days = ref(7);
  const selectedModel = ref('ALL');
  const selectedUserId = ref('ALL');
  const currency = ref<'CNY' | 'USD'>('CNY');
  const mainMetric = ref<'tokens' | 'cost' | 'requests'>('tokens');
  const activeTab = ref('records');
  const summary = ref<any>({});
  const resetRequests = ref<any[]>([]);

  const currencyOptions = [
    { label: '¥ CNY', value: 'CNY' },
    { label: '$ USD', value: 'USD' },
  ];

  const metricOptions = [
    { label: '按 Tokens', value: 'tokens' },
    { label: '按消费金额', value: 'cost' },
    { label: '按请求数', value: 'requests' },
  ];

  const currentOrgName = computed(() => {
    const found = orgList.value.find((o) => o.id === selectedOrgId.value);
    return found ? found.name : '未选择组织';
  });

  const pendingCount = computed(() => resetRequests.value.filter((r) => r.status === 'pending').length);

  const memberLabelMap = computed<Record<string, string>>(() => {
    const map: Record<string, string> = {};
    for (const m of memberList.value) {
      const uid = m.userId || m.id;
      if (uid) {
        map[uid] = m.email || m.name || uid;
      }
    }
    return map;
  });

  const memberOptions = computed(() =>
    memberList.value.map((m) => ({
      id: m.userId || m.id,
      label: m.email || m.name || m.userId || m.id,
    }))
  );

  const modelOptions = computed(() => {
    const set = new Set<string>();
    for (const item of summary.value.modelSeries || []) {
      if (item.modelName) set.add(item.modelName);
    }
    return Array.from(set);
  });

  const filteredRecords = computed(() => {
    const rows: any[] = summary.value.records || [];
    return rows.filter((r) => {
      const mName = r.modelDisplayName || r.upstreamModelName || r.gatewayModelId;
      if (selectedModel.value !== 'ALL' && mName !== selectedModel.value) return false;
      if (selectedUserId.value !== 'ALL' && r.userId !== selectedUserId.value) return false;
      return true;
    });
  });

  const filteredModelSeries = computed(() => {
    const all: any[] = summary.value.modelSeries || [];
    if (selectedModel.value === 'ALL') return all;
    return all.filter((m) => m.modelName === selectedModel.value);
  });

  /**
   * 当仅选择模型或成员筛选时，动态计算当前视图的 KPI 统计值
   */
  const displayStats = computed(() => {
    if (selectedModel.value === 'ALL' && selectedUserId.value === 'ALL') {
      return {
        requests: Number(summary.value.totalRequests || 0),
        promptTokens: Number(summary.value.totalPromptTokens || 0),
        completionTokens: Number(summary.value.totalCompletionTokens || 0),
        totalTokens: Number(summary.value.totalTokens || 0),
        costUsd: Number(summary.value.totalEstimatedCost || 0),
        avgLatencyMs: Number(summary.value.avgLatencyMs || 0),
        successRate: summary.value.successRate ?? 100,
      };
    }
    const rows = filteredRecords.value;
    let prompt = 0;
    let completion = 0;
    let cost = 0;
    let latency = 0;
    let ok = 0;
    for (const r of rows) {
      prompt += Number(r.promptTokens || 0);
      completion += Number(r.completionTokens || 0);
      cost += Number(r.estimatedCost || 0);
      latency += Number(r.latencyMs || 0);
      if (Number(r.httpStatus || 200) >= 200 && Number(r.httpStatus || 200) < 300) ok += 1;
    }
    return {
      requests: rows.length,
      promptTokens: prompt,
      completionTokens: completion,
      totalTokens: prompt + completion,
      costUsd: cost,
      avgLatencyMs: rows.length ? Math.round(latency / rows.length) : 0,
      successRate: rows.length ? Number(((ok * 100) / rows.length).toFixed(1)) : 100,
    };
  });

  const quotaForm = reactive<{
    dailyTokenLimit?: number | null;
    monthlyTokenLimit?: number | null;
    dailyCostLimit?: number | null;
    monthlyCostLimit?: number | null;
    rpmLimit: number;
  }>({
    dailyTokenLimit: null,
    monthlyTokenLimit: null,
    dailyCostLimit: null,
    monthlyCostLimit: null,
    rpmLimit: 60,
  });

  const memberQuotaForm = reactive<{
    userId: string;
    dailyTokenLimit?: number | null;
    monthlyTokenLimit?: number | null;
    dailyCostLimit?: number | null;
    rpmLimit: number;
  }>({
    userId: '',
    dailyTokenLimit: null,
    monthlyTokenLimit: null,
    dailyCostLimit: null,
    rpmLimit: 60,
  });

  const quotaPercent = computed(() => {
    if (!quotaForm.monthlyTokenLimit || quotaForm.monthlyTokenLimit <= 0) return 0;
    return Math.min(100, Math.round((displayStats.value.totalTokens / quotaForm.monthlyTokenLimit) * 100));
  });

  const mainChartTitle = computed(() => {
    if (mainMetric.value === 'cost') return `每日消费金额（${currency.value}）`;
    if (mainMetric.value === 'requests') return '每日 API 请求次数';
    return '每日 Tokens 消耗趋势';
  });

  const mainChartTotalText = computed(() => {
    if (mainMetric.value === 'cost') return `总计 ${formatMoney(displayStats.value.costUsd)}`;
    if (mainMetric.value === 'requests') return `总计 ${formatInt(displayStats.value.requests)} 次`;
    return `总计 ${formatInt(displayStats.value.totalTokens)}`;
  });

  const resetColumns = [
    { title: '申请成员', dataIndex: 'userId', width: 200 },
    { title: '申请原因', dataIndex: 'reason' },
    { title: '状态', dataIndex: 'status', width: 96 },
    { title: '提交时间', dataIndex: 'createTime', width: 170 },
    { title: '操作', dataIndex: 'action', width: 160 },
  ];

  const recordColumns = [
    { title: '调用时间', dataIndex: 'createTime', width: 170 },
    { title: '成员', key: 'member', width: 180 },
    { title: '模型（可读名）', key: 'model', width: 220 },
    { title: '状态', key: 'httpStatus', width: 84 },
    { title: '输入 / 输出 Token', key: 'tokens', width: 160 },
    { title: '估算费用', key: 'cost', width: 110 },
    { title: '耗时', key: 'latencyMs', width: 100 },
  ];

  function formatInt(val: any): string {
    return Number(val || 0).toLocaleString('zh-CN');
  }

  function formatMoney(usdVal: any): string {
    const usd = Number(usdVal || 0);
    if (currency.value === 'CNY') {
      const cny = usd * USD_TO_CNY;
      return `¥${cny.toFixed(cny > 0 && cny < 0.01 ? 4 : 2)}`;
    }
    return `$${usd.toFixed(usd > 0 && usd < 0.01 ? 4 : 2)}`;
  }

  function shortDate(iso: string): string {
    return iso && iso.length >= 10 ? iso.slice(5).replace('-', '/') : iso;
  }

  function resetFilters() {
    selectedModel.value = 'ALL';
    selectedUserId.value = 'ALL';
    renderAllCharts();
  }

  // --------------------- ECharts 实例管理 ---------------------
  const mainChartRef = ref<HTMLElement | null>(null);
  let mainChart: echarts.ECharts | null = null;
  const modelChartEls = new Map<string, HTMLElement>();
  const modelCharts = new Map<string, echarts.ECharts>();

  function setModelChartRef(el: any, idx: number, kind: 'req' | 'tok') {
    const key = `${idx}-${kind}`;
    if (el) {
      modelChartEls.set(key, el as HTMLElement);
    } else {
      modelChartEls.delete(key);
    }
  }

  function activeDailySeries(): any[] {
    if (selectedModel.value !== 'ALL') {
      const hit = (summary.value.modelSeries || []).find((m: any) => m.modelName === selectedModel.value);
      return hit?.daily || [];
    }
    return summary.value.dailySeries || [];
  }

  function renderMainChart() {
    if (!mainChartRef.value) return;
    if (!mainChart) {
      mainChart = echarts.init(mainChartRef.value);
    }
    const series = activeDailySeries();
    const dates = series.map((d) => shortDate(d.date));
    const values = series.map((d) => {
      if (mainMetric.value === 'cost') {
        const usd = Number(d.estimatedCost || 0);
        return Number((currency.value === 'CNY' ? usd * USD_TO_CNY : usd).toFixed(4));
      }
      if (mainMetric.value === 'requests') return Number(d.requests || 0);
      return Number(d.totalTokens || 0);
    });

    const axisColor = isDark.value ? '#A1A1AA' : '#71717A';
    const splitColor = isDark.value ? 'rgba(255,255,255,0.08)' : '#E4E4E7';

    mainChart.setOption({
      tooltip: { trigger: 'axis' },
      grid: { left: 52, right: 20, top: 20, bottom: 28 },
      xAxis: {
        type: 'category',
        data: dates,
        axisLine: { lineStyle: { color: splitColor } },
        axisLabel: { color: axisColor, fontSize: 11 },
      },
      yAxis: {
        type: 'value',
        splitLine: { lineStyle: { color: splitColor } },
        axisLabel: { color: axisColor, fontSize: 11 },
      },
      series: [
        {
          type: 'bar',
          data: values,
          barMaxWidth: 36,
          itemStyle: {
            color: '#2563EB',
            borderRadius: [5, 5, 0, 0],
          },
        },
      ],
    });
  }

  function renderModelCharts() {
    const axisColor = isDark.value ? '#A1A1AA' : '#71717A';
    const splitColor = isDark.value ? 'rgba(255,255,255,0.08)' : '#E4E4E7';

    filteredModelSeries.value.forEach((m: any, idx: number) => {
      const daily: any[] = m.daily || [];
      const dates = daily.map((d) => shortDate(d.date));

      // 左图：API 请求次数平滑面积曲线
      const reqKey = `${idx}-req`;
      const reqEl = modelChartEls.get(reqKey);
      if (reqEl) {
        let inst = modelCharts.get(reqKey);
        if (!inst) {
          inst = echarts.init(reqEl);
          modelCharts.set(reqKey, inst);
        }
        inst.setOption({
          tooltip: { trigger: 'axis' },
          grid: { left: 42, right: 16, top: 16, bottom: 24 },
          xAxis: {
            type: 'category',
            data: dates,
            axisLine: { lineStyle: { color: splitColor } },
            axisLabel: { color: axisColor, fontSize: 11 },
          },
          yAxis: {
            type: 'value',
            minInterval: 1,
            splitLine: { lineStyle: { color: splitColor } },
            axisLabel: { color: axisColor, fontSize: 11 },
          },
          series: [
            {
              name: '请求次数',
              type: 'line',
              smooth: true,
              showSymbol: false,
              data: daily.map((d) => Number(d.requests || 0)),
              lineStyle: { color: '#2563EB', width: 2.2 },
              areaStyle: {
                color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                  { offset: 0, color: 'rgba(37, 99, 235, 0.32)' },
                  { offset: 1, color: 'rgba(37, 99, 235, 0.02)' },
                ]),
              },
            },
          ],
        });
      }

      // 右图：输入 vs 输出 Token 堆叠柱状图
      const tokKey = `${idx}-tok`;
      const tokEl = modelChartEls.get(tokKey);
      if (tokEl) {
        let inst = modelCharts.get(tokKey);
        if (!inst) {
          inst = echarts.init(tokEl);
          modelCharts.set(tokKey, inst);
        }
        inst.setOption({
          tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
          grid: { left: 48, right: 16, top: 16, bottom: 24 },
          xAxis: {
            type: 'category',
            data: dates,
            axisLine: { lineStyle: { color: splitColor } },
            axisLabel: { color: axisColor, fontSize: 11 },
          },
          yAxis: {
            type: 'value',
            splitLine: { lineStyle: { color: splitColor } },
            axisLabel: { color: axisColor, fontSize: 11 },
          },
          series: [
            {
              name: '输出 Token',
              type: 'bar',
              stack: 'tokens',
              barMaxWidth: 26,
              data: daily.map((d) => Number(d.completionTokens || 0)),
              itemStyle: { color: '#2563EB' },
            },
            {
              name: '输入 Token',
              type: 'bar',
              stack: 'tokens',
              barMaxWidth: 26,
              data: daily.map((d) => Number(d.promptTokens || 0)),
              itemStyle: { color: '#93C5FD', borderRadius: [4, 4, 0, 0] },
            },
          ],
        });
      }
    });
  }

  function renderAllCharts() {
    nextTick(() => {
      renderMainChart();
      renderModelCharts();
    });
  }

  function handleResize() {
    mainChart?.resize();
    modelCharts.forEach((c) => c.resize());
  }

  watch([currency, isDark], () => {
    renderAllCharts();
  });

  // --------------------- CSV 导出 ---------------------
  function exportCsv() {
    const header = ['调用时间', '请求ID', '成员', '模型', '提供商', '状态码', '输入Token', '输出Token', '估算费用(USD)', '耗时(ms)'];
    const lines = [header.join(',')];
    for (const r of filteredRecords.value) {
      const row = [
        r.createTime || '',
        r.requestId || '',
        memberLabelMap.value[r.userId] || r.userId || '',
        r.modelDisplayName || r.upstreamModelName || r.gatewayModelId || '',
        r.providerName || '',
        r.httpStatus ?? 200,
        r.promptTokens ?? 0,
        r.completionTokens ?? 0,
        r.estimatedCost ?? 0,
        r.latencyMs ?? 0,
      ].map((cell) => `"${String(cell).replace(/"/g, '""')}"`);
      lines.push(row.join(','));
    }
    const blob = new Blob(['\uFEFF' + lines.join('\n')], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `haoz-work-usage-${days.value}d.csv`;
    a.click();
    URL.revokeObjectURL(url);
  }

  // --------------------- 数据加载与额度治理 ---------------------
  async function init() {
    const res = await openworkAdminApi.listOrgs();
    orgList.value = res.data || [];
    if (orgList.value.length > 0) {
      selectedOrgId.value = orgList.value[0].id;
      await loadAll();
    }
  }

  async function loadAll() {
    if (!selectedOrgId.value) return;
    loading.value = true;
    try {
      const [sumRes, reqRes, memRes, quotaRes] = await Promise.allSettled([
        openworkAdminApi.getOrgUsageSummary(selectedOrgId.value, days.value),
        openworkAdminApi.listResetRequests(selectedOrgId.value),
        openworkAdminApi.listMembers(selectedOrgId.value),
        openworkAdminApi.getOrgDefaultQuota(selectedOrgId.value),
      ]);
      summary.value = sumRes.status === 'fulfilled' ? sumRes.value?.data || {} : {};
      resetRequests.value = reqRes.status === 'fulfilled' ? reqRes.value?.data || [] : [];
      memberList.value = memRes.status === 'fulfilled' ? memRes.value?.data || [] : [];
      const q = quotaRes.status === 'fulfilled' ? quotaRes.value?.data : null;
      quotaForm.dailyTokenLimit = q?.dailyTokenLimit ?? null;
      quotaForm.monthlyTokenLimit = q?.monthlyTokenLimit ?? null;
      quotaForm.dailyCostLimit = q?.dailyCostLimit ?? null;
      quotaForm.monthlyCostLimit = q?.monthlyCostLimit ?? null;
      quotaForm.rpmLimit = q?.rpmLimit ?? 60;
      renderAllCharts();
    } finally {
      loading.value = false;
    }
  }

  async function saveOrgQuota() {
    await openworkAdminApi.saveOrgDefaultQuota(selectedOrgId.value, { ...quotaForm });
    message.success('组织默认额度策略已保存');
    await loadAll();
  }

  async function saveMemberQuota() {
    if (!memberQuotaForm.userId) return;
    await openworkAdminApi.saveMemberQuota(selectedOrgId.value, memberQuotaForm.userId, {
      dailyTokenLimit: memberQuotaForm.dailyTokenLimit,
      monthlyTokenLimit: memberQuotaForm.monthlyTokenLimit,
      dailyCostLimit: memberQuotaForm.dailyCostLimit,
      rpmLimit: memberQuotaForm.rpmLimit,
    });
    message.success('成员专属额度策略已保存');
  }

  const reviewModalVisible = ref(false);
  const reviewTarget = ref<any>(null);
  const reviewForm = reactive<{ approved: boolean; reviewNote: string; newDailyTokenLimit?: number }>({
    approved: true,
    reviewNote: '',
    newDailyTokenLimit: undefined,
  });

  function openReviewModal(record: any, approved: boolean) {
    reviewTarget.value = record;
    reviewForm.approved = approved;
    reviewForm.reviewNote = approved ? '同意提额并清零周期计数' : '暂不满足提额条件';
    reviewForm.newDailyTokenLimit = undefined;
    reviewModalVisible.value = true;
  }

  async function submitReview() {
    await openworkAdminApi.reviewResetRequest(selectedOrgId.value, reviewTarget.value.id, { ...reviewForm });
    message.success(reviewForm.approved ? '已通过并立即恢复成员放行' : '已驳回申请');
    reviewModalVisible.value = false;
    await loadAll();
  }

  onMounted(() => {
    window.addEventListener('resize', handleResize);
    init();
  });

  onUnmounted(() => {
    window.removeEventListener('resize', handleResize);
    mainChart?.dispose();
    modelCharts.forEach((c) => c.dispose());
    modelCharts.clear();
  });
</script>

<style lang="less" scoped>
  .usage-dashboard {
    display: flex;
    flex-direction: column;
    gap: 16px;
  }

  .usage-header {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-end;
    justify-content: space-between;
    gap: 12px;
  }

  .usage-title {
    margin: 0;
    font-size: 20px;
    font-weight: 700;
    letter-spacing: -0.02em;
    color: var(--hw-text-primary);
  }

  .usage-subtitle {
    margin: 4px 0 0;
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .header-right {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
  }

  .quota-hero-card {
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 18px 20px;
    box-shadow: var(--hw-card-shadow);
    height: 100%;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .hero-top {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
  }

  .hero-label {
    font-size: 13px;
    font-weight: 600;
    color: var(--hw-text-secondary);
    display: inline-flex;
    align-items: center;
    gap: 8px;
  }

  .hero-main {
    display: flex;
    align-items: baseline;
    gap: 6px;
  }

  .hero-num {
    font-size: 28px;
    font-weight: 700;
    letter-spacing: -0.03em;
    font-variant-numeric: tabular-nums;
    color: var(--hw-text-primary);
  }

  .hero-unit {
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .hero-foot {
    display: flex;
    justify-content: space-between;
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .filter-toolbar {
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 12px 16px;
  }

  .kpi-box {
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 16px 18px;
    box-shadow: var(--hw-card-shadow);
  }

  .kpi-lbl {
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .kpi-val {
    font-size: 24px;
    font-weight: 700;
    letter-spacing: -0.02em;
    font-variant-numeric: tabular-nums;
    color: var(--hw-text-primary);
    margin-top: 6px;

    small {
      font-size: 12px;
      font-weight: 500;
      color: var(--hw-text-muted);
    }
  }

  .kpi-sub {
    font-size: 11px;
    color: var(--hw-text-muted);
    margin-top: 4px;
  }

  .chart-card {
    :deep(.ant-card-body) {
      padding: 18px 20px;
    }
  }

  .chart-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 10px;
    gap: 10px;
  }

  .chart-title {
    font-size: 14px;
    font-weight: 600;
    color: var(--hw-text-primary);
    display: flex;
    align-items: baseline;
    gap: 8px;

    small {
      font-size: 12px;
      font-weight: 500;
      color: var(--hw-text-muted);
    }
  }

  .main-chart-box {
    width: 100%;
    height: 240px;
  }

  .mini-chart-box {
    width: 100%;
    height: 185px;
  }

  .model-block {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .model-block-head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    padding-left: 2px;
  }

  .model-block-name {
    font-size: 15px;
    font-weight: 700;
    color: var(--hw-text-primary);
  }

  .model-block-meta {
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .legend-inline {
    display: inline-flex;
    align-items: center;
    gap: 12px;
    font-size: 11px;
    color: var(--hw-text-muted);
  }

  .dot {
    display: inline-block;
    width: 8px;
    height: 8px;
    border-radius: 2px;
    margin-right: 4px;
  }

  .dot-in {
    background: #93c5fd;
  }

  .dot-out {
    background: #2563eb;
  }

  .model-cell {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .sub-mono {
    font-size: 11px;
    color: var(--hw-text-muted);
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  }

  .mono-num {
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-size: 12px;
  }

  .quota-sub-title {
    font-size: 13px;
    font-weight: 600;
    color: var(--hw-text-primary);
    margin-bottom: 14px;
    padding-bottom: 8px;
    border-bottom: 1px solid var(--hw-border);
  }
</style>
