<!--
  * 智能问数 ChatBI（Phase 3）
  * 左侧：已生效企业官方指标速查 + 最近问数审计记录
  * 右侧：只读数据源切换与 Schema 同步、自然语言问数、可折叠并可手工修改重跑的只读 SQL、6 种 ECharts 视图一键切换与 CSV 导出
-->
<template>
  <div class="bi-page">
    <div class="page-head">
      <div>
        <h1 class="page-title">智能问数</h1>
        <p class="page-desc">用自然语言查询已接入的只读业务库。系统优先匹配已生效的企业指标口径，经 AST 只读护栏校验后执行出图，不会改动任何业务数据</p>
      </div>
      <a-space wrap>
        <a-select v-model:value="selectedOrgId" style="width: 200px" placeholder="选择组织" @change="onOrgChange">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }}
          </a-select-option>
        </a-select>
        <a-select v-model:value="selectedDsId" style="width: 240px" placeholder="选择只读数据源">
          <a-select-option v-for="ds in dsList" :key="ds.id" :value="ds.id">
            {{ ds.name }} ({{ ds.dbType }} · {{ ds.tableCount }}表)
          </a-select-option>
        </a-select>
        <a-button :loading="syncingSchema" :disabled="!selectedDsId" @click="handleSyncSchema">同步表结构</a-button>
        <a-button :disabled="!selectedOrgId" @click="openDsModal">+ 配置数据源</a-button>
      </a-space>
    </div>

    <div class="bi-layout">
      <!-- ==================== 左侧边栏：官方指标速查 + 最近问数 ==================== -->
      <div class="bi-side">
        <a-card :bordered="false" size="small" class="side-card mb-12" title="已生效指标口径">
          <a-empty v-if="approvedMetrics.length === 0" :image="Empty.PRESENTED_IMAGE_SIMPLE" description="暂无已发布指标" />
          <div v-else class="metric-quick-list">
            <div
              v-for="m in approvedMetrics"
              :key="m.id"
              class="metric-quick-item"
              @click="fillQuestion(`统计各维度「${m.name}」的表现与趋势`)"
            >
              <div class="mq-top">
                <span class="mq-name">{{ m.name }}</span>
                <span class="mq-no">{{ m.metricNo }}</span>
              </div>
              <div class="mq-def">{{ m.definition }}</div>
              <div v-if="m.formulaExpr" class="mq-formula">{{ m.formulaExpr }}</div>
            </div>
          </div>
        </a-card>

        <a-card :bordered="false" size="small" class="side-card" title="最近问数记录">
          <a-empty v-if="queryLogs.length === 0" :image="Empty.PRESENTED_IMAGE_SIMPLE" description="暂无问数记录" />
          <div v-else class="log-list">
            <div v-for="l in queryLogs" :key="l.id" class="log-item" @click="fillQuestion(l.question)">
              <div class="log-q">{{ l.question }}</div>
              <div class="log-meta">
                <a-tag v-if="l.status === 'success'" color="success" size="small">成功 · {{ l.rowCount }}行</a-tag>
                <a-tag v-else-if="l.status === 'blocked'" color="warning" size="small">已拦截</a-tag>
                <a-tag v-else color="error" size="small">失败</a-tag>
                <span class="muted-text">{{ l.durationMs }}ms</span>
              </div>
            </div>
          </div>
        </a-card>
      </div>

      <!-- ==================== 右侧问数画布 ==================== -->
      <div class="bi-main">
        <a-card :bordered="false" class="ask-card mb-16">
          <div class="ask-row">
            <a-input
              v-model:value="questionInput"
              size="large"
              placeholder="输入您想查的业务数据，例如：统计近 6 个月各月销售额趋势"
              @pressEnter="runNaturalQuery"
            />
            <a-button type="primary" size="large" :loading="querying" :disabled="!selectedDsId" @click="runNaturalQuery">
              查询并出图
            </a-button>
          </div>
          <div class="sample-row">
            <span class="muted-text">试试问：</span>
            <a-tag v-for="q in sampleQuestions" :key="q" class="sample-tag" @click="fillAndRun(q)">{{ q }}</a-tag>
          </div>
        </a-card>

        <a-card v-if="currentResult" :bordered="false" class="result-card">
          <div class="res-head">
            <a-space wrap>
              <span class="res-title">查询结果</span>
              <a-tag v-for="m in currentResult.matchedMetrics" :key="m.id" color="purple">
                命中指标：{{ m.name }} ({{ m.metricNo }})
              </a-tag>
              <a-tag color="success">已过只读校验 · LIMIT 200 · {{ currentResult.durationMs }} ms</a-tag>
              <a-tag v-if="currentResult.autoCorrected" color="blue">已自动修正 SQL</a-tag>
            </a-space>
            <a-space wrap>
              <a-segmented
                v-model:value="activeChartType"
                :options="chartTypeOptions"
                @change="onChartTypeChange"
              />
              <a-button size="small" :disabled="currentResult.rows.length === 0" @click="exportCsv">导出 CSV</a-button>
            </a-space>
          </div>

          <div class="res-summary">{{ currentResult.summary }}</div>

          <!-- 可折叠且支持手工微调重跑的只读 SQL -->
          <div class="sql-box">
            <a-button type="link" size="small" class="sql-toggle" @click="sqlExpanded = !sqlExpanded">
              {{ sqlExpanded ? '▼ 收起只读 SQL' : '▶ 查看或微调执行的只读 SQL' }}
            </a-button>
            <div v-if="sqlExpanded" class="sql-editor-wrap">
              <a-textarea v-model:value="editableSql" :rows="4" class="sql-textarea" />
              <div class="sql-actions">
                <span class="muted-text">支持直接微调只读 SELECT 语句，提交后依然强制通过 JSqlParser 只读安全护栏</span>
                <a-button size="small" type="primary" :loading="runningManualSql" @click="runManualSql">
                  按修改后 SQL 重跑
                </a-button>
              </div>
            </div>
          </div>

          <!-- 6 种视图渲染区 -->
          <div class="viz-stage">
            <!-- KPI 指标卡 -->
            <div v-if="activeChartType === 'kpi'" class="kpi-grid">
              <div v-for="(val, col) in (currentResult.rows[0] || {})" :key="col" class="kpi-card">
                <div class="kpi-label">{{ col }}</div>
                <div class="kpi-val">{{ val }}</div>
              </div>
            </div>

            <!-- 明细表 -->
            <a-table
              v-else-if="activeChartType === 'table'"
              :data-source="currentResult.rows"
              :columns="tableColumns"
              size="small"
              :scroll="{ x: true }"
              :pagination="{ pageSize: 15, showSizeChanger: false }"
            />

            <!-- ECharts 4 种图形（柱状图 / 折线图 / 水平排行 / 环形占比） -->
            <div v-else ref="biChartRef" class="bi-chart-canvas" />
          </div>

          <!-- 下钻追问建议 -->
          <div v-if="currentResult.followUps?.length" class="followup-row">
            <span class="muted-text">继续下钻：</span>
            <a-tag
              v-for="f in currentResult.followUps"
              :key="f"
              class="sample-tag"
              @click="fillQuestion(f)"
            >
              {{ f }}
            </a-tag>
          </div>
        </a-card>

        <a-card v-else :bordered="false" class="empty-result-card">
          <a-empty description="选择只读数据源并输入业务问题，系统将自动匹配官方指标、生成受控只读 SQL 并渲染可视化图表" />
        </a-card>
      </div>
    </div>

    <!-- 配置只读数据源弹窗 -->
    <a-modal
      v-model:open="dsModalOpen"
      title="新增只读业务数据源"
      :confirm-loading="savingDs"
      width="560px"
      @ok="submitCreateDs"
    >
      <a-alert
        type="info"
        show-icon
        class="mb-16"
        message="强烈建议配置仅具 SELECT 权限的只读数据库账号；密码将使用 AES-256-GCM 加密落库，绝不回显或传入大模型"
      />
      <a-form :model="dsForm" layout="vertical">
        <a-form-item label="数据源名称" required>
          <a-input v-model:value="dsForm.name" placeholder="例如：销售经营分析只读库" />
        </a-form-item>
        <a-form-item label="数据库类型" required>
          <a-radio-group v-model:value="dsForm.dbType">
            <a-radio value="postgresql">PostgreSQL</a-radio>
            <a-radio value="mysql">MySQL</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="JDBC 连接地址" required>
          <a-input
            v-model:value="dsForm.jdbcUrl"
            :placeholder="dsForm.dbType === 'mysql' ? 'jdbc:mysql://127.0.0.1:3306/sales_db' : 'jdbc:postgresql://127.0.0.1:5432/haoz_work?currentSchema=public'"
          />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="只读账号" required>
              <a-input v-model:value="dsForm.username" placeholder="readonly_user" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="密码" required>
              <a-input-password v-model:value="dsForm.password" placeholder="加密保存" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { Empty, message } from 'ant-design-vue';
import * as echarts from 'echarts';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const dsList = ref<any[]>([]);
const selectedDsId = ref('');
const approvedMetrics = ref<any[]>([]);
const queryLogs = ref<any[]>([]);

const syncingSchema = ref(false);
const querying = ref(false);
const runningManualSql = ref(false);
const questionInput = ref('');
const currentResult = ref<any | null>(null);
const activeChartType = ref<string>('bar');
const sqlExpanded = ref(false);
const editableSql = ref('');

const biChartRef = ref<HTMLElement | null>(null);
let biChart: echarts.ECharts | null = null;

const sampleQuestions = [
  '统计近 6 个月各月销售额趋势',
  '按大区查看本季度销售额占比',
  '查询排名前 10 的客户订单金额',
];

const chartTypeOptions = [
  { label: '柱状图', value: 'bar' },
  { label: '折线图', value: 'line' },
  { label: '排行条', value: 'hbar' },
  { label: '环形图', value: 'pie' },
  { label: '指标卡', value: 'kpi' },
  { label: '明细表', value: 'table' },
];

const dsModalOpen = ref(false);
const savingDs = ref(false);
const dsForm = reactive({
  name: '',
  dbType: 'postgresql',
  jdbcUrl: '',
  username: '',
  password: '',
});

const tableColumns = computed(() =>
  (currentResult.value?.columns || []).map((col: string) => ({
    title: col,
    dataIndex: col,
    key: col,
    ellipsis: true,
  }))
);

async function initPage() {
  try {
    const res = await openworkAdminApi.listOrgs();
    orgList.value = res.data || [];
    if (orgList.value.length > 0) {
      selectedOrgId.value = orgList.value[0].id;
      await onOrgChange();
    }
  } catch (e: any) {
    message.error(e?.message || '加载组织失败');
  }
}

async function onOrgChange() {
  selectedDsId.value = '';
  currentResult.value = null;
  if (!selectedOrgId.value) return;
  const [dsRes, metricRes, logRes] = await Promise.all([
    openworkAdminApi.listBiDatasources(selectedOrgId.value),
    openworkAdminApi.listKbMetrics(selectedOrgId.value, { status: 'approved' }),
    openworkAdminApi.listBiLogs(selectedOrgId.value, 20),
  ]);
  dsList.value = dsRes.data || [];
  approvedMetrics.value = metricRes.data || [];
  queryLogs.value = logRes.data || [];
  if (dsList.value.length > 0) {
    selectedDsId.value = dsList.value[0].id;
  }
}

function openDsModal() {
  Object.assign(dsForm, { name: '', dbType: 'postgresql', jdbcUrl: '', username: '', password: '' });
  dsModalOpen.value = true;
}

async function submitCreateDs() {
  if (!dsForm.name.trim() || !dsForm.jdbcUrl.trim() || !dsForm.username.trim()) {
    message.warning('请填写完整的数据源信息');
    return;
  }
  savingDs.value = true;
  try {
    const res = await openworkAdminApi.createBiDatasource(selectedOrgId.value, { ...dsForm });
    message.success('只读数据源已添加');
    dsModalOpen.value = false;
    await onOrgChange();
    if (res.data?.id) {
      selectedDsId.value = res.data.id;
    }
  } catch (e: any) {
    message.error(e?.message || '添加数据源失败');
  } finally {
    savingDs.value = false;
  }
}

async function handleSyncSchema() {
  if (!selectedDsId.value) return;
  syncingSchema.value = true;
  try {
    const res = await openworkAdminApi.syncBiSchema(selectedOrgId.value, selectedDsId.value);
    message.success(`表结构同步成功，共采集 ${res.data?.tableCount ?? 0} 张表`);
    await onOrgChange();
  } catch (e: any) {
    message.error(e?.message || '同步表结构失败');
  } finally {
    syncingSchema.value = false;
  }
}

function fillQuestion(q: string) {
  questionInput.value = q;
}

function fillAndRun(q: string) {
  questionInput.value = q;
  if (selectedDsId.value) {
    runNaturalQuery();
  }
}

async function runNaturalQuery() {
  if (!selectedDsId.value) {
    message.warning('请先配置并选择一个只读数据源');
    return;
  }
  if (!questionInput.value.trim()) {
    message.warning('请输入要查询的数据问题');
    return;
  }
  querying.value = true;
  try {
    const res = await openworkAdminApi.queryBi(selectedOrgId.value, {
      datasourceId: selectedDsId.value,
      question: questionInput.value.trim(),
    });
    applyQueryResult(res.data);
    refreshLogs();
  } catch (e: any) {
    message.error(e?.message || '问数失败');
  } finally {
    querying.value = false;
  }
}

async function runManualSql() {
  if (!selectedDsId.value || !editableSql.value.trim()) return;
  runningManualSql.value = true;
  try {
    const res = await openworkAdminApi.executeBiManualSql(selectedOrgId.value, {
      datasourceId: selectedDsId.value,
      sql: editableSql.value.trim(),
      question: questionInput.value.trim() || '手工微调只读 SQL',
    });
    applyQueryResult(res.data);
    refreshLogs();
    message.success('已按修改后的只读 SQL 重跑完成');
  } catch (e: any) {
    message.error(e?.message || 'SQL 执行失败');
  } finally {
    runningManualSql.value = false;
  }
}

async function refreshLogs() {
  if (!selectedOrgId.value) return;
  try {
    const res = await openworkAdminApi.listBiLogs(selectedOrgId.value, 20);
    queryLogs.value = res.data || [];
  } catch {
    // ignore
  }
}

async function applyQueryResult(data: any) {
  currentResult.value = data;
  editableSql.value = data?.sql || '';
  activeChartType.value = data?.recommendedChart || 'table';
  await nextTick();
  renderBiChart();
}

async function onChartTypeChange() {
  await nextTick();
  renderBiChart();
}

function renderBiChart() {
  if (!currentResult.value) return;
  if (activeChartType.value === 'table' || activeChartType.value === 'kpi') {
    biChart?.dispose();
    biChart = null;
    return;
  }
  if (!biChartRef.value) return;
  if (!biChart) {
    biChart = echarts.init(biChartRef.value);
  }
  const cols: string[] = currentResult.value.columns || [];
  const rows: any[] = currentResult.value.rows || [];
  if (cols.length < 2 || rows.length === 0) {
    biChart.clear();
    return;
  }
  const xCol = cols[0];
  const yCol = cols.find((c, idx) => idx > 0 && typeof rows[0][c] === 'number') || cols[1];
  const xData = rows.map((r) => String(r[xCol] ?? ''));
  const yData = rows.map((r) => Number(r[yCol] ?? 0));

  if (activeChartType.value === 'pie') {
    biChart.setOption(
      {
        tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
        legend: { bottom: 0 },
        series: [
          {
            name: yCol,
            type: 'pie',
            radius: ['42%', '70%'],
            itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
            data: rows.map((r) => ({ name: String(r[xCol] ?? ''), value: Number(r[yCol] ?? 0) })),
          },
        ],
      },
      true
    );
    return;
  }

  if (activeChartType.value === 'hbar') {
    biChart.setOption(
      {
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
        grid: { left: 110, right: 32, top: 20, bottom: 30 },
        xAxis: { type: 'value' },
        yAxis: { type: 'category', data: [...xData].reverse() },
        series: [
          {
            name: yCol,
            type: 'bar',
            barMaxWidth: 24,
            itemStyle: { borderRadius: [0, 6, 6, 0], color: '#2563eb' },
            data: [...yData].reverse(),
          },
        ],
      },
      true
    );
    return;
  }

  const isLine = activeChartType.value === 'line';
  biChart.setOption(
    {
      tooltip: { trigger: 'axis' },
      grid: { left: 56, right: 24, top: 24, bottom: 40 },
      xAxis: { type: 'category', data: xData },
      yAxis: { type: 'value', name: yCol },
      series: [
        {
          name: yCol,
          type: isLine ? 'line' : 'bar',
          smooth: isLine,
          barMaxWidth: 36,
          areaStyle: isLine ? { color: 'rgba(37, 99, 235, 0.12)' } : undefined,
          itemStyle: { color: '#2563eb', borderRadius: isLine ? 0 : [6, 6, 0, 0] },
          data: yData,
        },
      ],
    },
    true
  );
}

function exportCsv() {
  if (!currentResult.value?.columns?.length) return;
  const cols: string[] = currentResult.value.columns;
  const rows: any[] = currentResult.value.rows || [];
  const escape = (v: any) => `"${String(v ?? '').replace(/"/g, '""')}"`;
  const lines = [cols.map(escape).join(','), ...rows.map((r) => cols.map((c) => escape(r[c])).join(','))];
  const blob = new Blob(['\uFEFF' + lines.join('\n')], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `chatbi_${Date.now()}.csv`;
  a.click();
  URL.revokeObjectURL(url);
}

function onResize() {
  biChart?.resize();
}

onMounted(() => {
  initPage();
  window.addEventListener('resize', onResize);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize);
  biChart?.dispose();
  biChart = null;
});
</script>

<style scoped lang="less">
.bi-page {
  padding: 4px 0 24px;
}

.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
}

.page-desc {
  margin: 4px 0 0;
  font-size: 13px;
  color: #6b7280;
}

.bi-layout {
  display: grid;
  grid-template-columns: 290px 1fr;
  gap: 16px;

  @media (max-width: 1024px) {
    grid-template-columns: 1fr;
  }
}

.side-card,
.ask-card,
.result-card,
.empty-result-card {
  border-radius: 12px;
}

.mb-12 {
  margin-bottom: 12px;
}

.mb-16 {
  margin-bottom: 16px;
}

.metric-quick-list,
.log-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 280px;
  overflow-y: auto;
}

.metric-quick-item,
.log-item {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 8px;
  padding: 8px 10px;
  cursor: pointer;
  transition: border-color 0.15s ease;

  &:hover {
    border-color: #2563eb;
  }
}

.mq-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
}

.mq-name {
  font-weight: 600;
  font-size: 13px;
}

.mq-no {
  font-size: 11px;
  color: #6b7280;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.mq-def {
  font-size: 12px;
  color: #4b5563;
  margin-top: 2px;
}

.mq-formula {
  font-size: 11px;
  color: #4f46e5;
  margin-top: 2px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.log-q {
  font-size: 12px;
  font-weight: 500;
  margin-bottom: 4px;
}

.log-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.ask-row {
  display: flex;
  gap: 10px;
}

.sample-row {
  margin-top: 10px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.sample-tag {
  cursor: pointer;
}

.res-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.res-title {
  font-size: 15px;
  font-weight: 600;
}

.res-summary {
  padding: 10px 14px;
  border-radius: 8px;
  background: rgba(37, 99, 235, 0.05);
  color: #1f2937;
  font-size: 13px;
  margin-bottom: 12px;
}

.sql-box {
  margin-bottom: 14px;
}

.sql-toggle {
  padding-left: 0;
}

.sql-editor-wrap {
  margin-top: 6px;
  padding: 10px;
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 8px;
  background: #f8fafc;
}

.sql-textarea {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
}

.sql-actions {
  margin-top: 8px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.viz-stage {
  min-height: 320px;
}

.bi-chart-canvas {
  width: 100%;
  height: 360px;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 12px;
  padding: 12px 0;
}

.kpi-card {
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 16px;
  background: var(--hw-surface, #ffffff);
}

.kpi-label {
  font-size: 12px;
  color: #6b7280;
}

.kpi-val {
  margin-top: 6px;
  font-size: 26px;
  font-weight: 700;
  color: #111827;
}

.followup-row {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--hw-border, #f3f4f6);
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.muted-text {
  font-size: 12px;
  color: #6b7280;
}
</style>
