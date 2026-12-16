<!--
  * 智能问数 ChatBI（V2.1 多轮分析 + 表白名单与枚举采样）
  * 左侧：已生效企业官方指标速查 + 最近问数审计记录
  * 右侧：只读数据源切换、同步表结构、表白名单与枚举预览抽屉、多轮独立卡片流（每轮独立 6 视图/SQL 改写重跑/CSV 导出）与「开启新对话」
-->
<template>
  <div class="bi-page">
    <div class="page-head">
      <div>
        <h1 class="page-title">智能问数</h1>
        <p class="page-desc">用自然语言查询白名单内的只读业务表；支持连续多轮追问下钻，每轮 SQL 均经 AST 只读与表白名单双护栏校验</p>
      </div>
      <a-space wrap>
        <a-select v-model:value="selectedOrgId" style="width: 190px" placeholder="选择组织" @change="onOrgChange">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }}
          </a-select-option>
        </a-select>
        <a-select v-model:value="selectedDsId" style="width: 230px" placeholder="选择只读数据源" @change="onDsChange">
          <a-select-option v-for="ds in dsList" :key="ds.id" :value="ds.id">
            {{ ds.name }} ({{ ds.dbType }} · {{ ds.tableCount }}表)
          </a-select-option>
        </a-select>
        <a-button :loading="syncingSchema" :disabled="!selectedDsId" @click="handleSyncSchema">同步表结构</a-button>
        <a-button :disabled="!currentDs" @click="openWhitelistDrawer">
          表白名单 ({{ whitelistBadge }})
        </a-button>
        <a-button :disabled="!selectedOrgId" @click="openDsModal">+ 配置数据源</a-button>
        <a-button v-if="turns.length > 0" @click="resetConversation">开启新对话</a-button>
      </a-space>
    </div>

    <div class="bi-layout">
      <!-- ==================== 左侧边栏 ==================== -->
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

      <!-- ==================== 右侧多轮问数画布 ==================== -->
      <div class="bi-main">
        <!-- 多轮卡片流 -->
        <div v-if="turns.length > 0" class="turns-stack mb-16">
          <a-card v-for="(turn, idx) in turns" :key="turn.uid" :bordered="false" class="result-card">
            <div class="res-head">
              <a-space wrap>
                <span class="turn-badge">第 {{ idx + 1 }} 轮</span>
                <span class="res-title">{{ turn.question }}</span>
                <a-tag v-for="m in turn.matchedMetrics" :key="m.id" color="purple">
                  指标：{{ m.name }}
                </a-tag>
                <a-tag color="success">已过只读校验 · LIMIT 200 · {{ turn.durationMs }} ms</a-tag>
                <a-tag v-if="turn.autoCorrected" color="blue">已自动修正 SQL</a-tag>
              </a-space>
              <a-space wrap>
                <a-segmented
                  v-model:value="turn.activeChartType"
                  :options="chartTypeOptions"
                  @change="() => renderTurnChart(turn)"
                />
                <a-button size="small" :disabled="turn.rows.length === 0" @click="exportCsv(turn)">导出 CSV</a-button>
              </a-space>
            </div>

            <div class="res-summary">{{ turn.summary }}</div>

            <!-- 可折叠且支持手工微调重跑的只读 SQL -->
            <div class="sql-box">
              <a-button type="link" size="small" class="sql-toggle" @click="turn.sqlExpanded = !turn.sqlExpanded">
                {{ turn.sqlExpanded ? '▼ 收起只读 SQL' : '▶ 查看或微调执行的只读 SQL' }}
              </a-button>
              <div v-if="turn.sqlExpanded" class="sql-editor-wrap">
                <a-textarea v-model:value="turn.editableSql" :rows="4" class="sql-textarea" />
                <div class="sql-actions">
                  <span class="muted-text">支持直接微调只读 SELECT 语句，提交后依然强制通过 JSqlParser 只读与白名单护栏</span>
                  <a-button size="small" type="primary" :loading="turn.rerunning" @click="runManualSqlForTurn(turn)">
                    按修改后 SQL 重跑
                  </a-button>
                </div>
              </div>
            </div>

            <!-- 6 种视图渲染区 -->
            <div class="viz-stage">
              <div v-if="turn.activeChartType === 'kpi'" class="kpi-grid">
                <div v-for="(val, col) in (turn.rows[0] || {})" :key="col" class="kpi-card">
                  <div class="kpi-label">{{ col }}</div>
                  <div class="kpi-val">{{ val }}</div>
                </div>
              </div>

              <a-table
                v-else-if="turn.activeChartType === 'table'"
                :data-source="turn.rows"
                :columns="buildTableColumns(turn.columns)"
                size="small"
                :scroll="{ x: true }"
                :pagination="{ pageSize: 12, showSizeChanger: false }"
              />

              <div v-else :ref="(el) => bindTurnChartEl(turn.uid, el as HTMLElement | null)" class="bi-chart-canvas" />
            </div>

            <div v-if="turn.followUps?.length && idx === turns.length - 1" class="followup-row">
              <span class="muted-text">继续下钻：</span>
              <a-tag v-for="f in turn.followUps" :key="f" class="sample-tag" @click="fillAndRun(f)">
                {{ f }}
              </a-tag>
            </div>
          </a-card>
        </div>

        <a-card v-else :bordered="false" class="empty-result-card mb-16">
          <a-empty description="选择只读数据源并输入业务问题，支持连续多轮追问下钻与 6 种图表切换" />
        </a-card>

        <!-- 底部提问框（带当前上下文轮数轻提示） -->
        <a-card :bordered="false" class="ask-card">
          <div v-if="turns.length > 0" class="context-strip">
            <span class="muted-text">当前为连续追问模式（自动关联最近 {{ Math.min(3, turns.length) }} 轮 SQL 上下文）</span>
            <a-button type="link" size="small" @click="resetConversation">新开话题</a-button>
          </div>
          <div class="ask-row">
            <a-input
              v-model:value="questionInput"
              size="large"
              :placeholder="turns.length > 0 ? '继续追问，例如：只看华东区并按金额降序排列' : '输入您想查的业务数据，例如：统计近 6 个月各月销售额趋势'"
              @pressEnter="runNaturalQuery"
            />
            <a-button type="primary" size="large" :loading="querying" :disabled="!selectedDsId" @click="runNaturalQuery">
              {{ turns.length > 0 ? '发送追问' : '查询并出图' }}
            </a-button>
          </div>
          <div class="sample-row">
            <span class="muted-text">试试问：</span>
            <a-tag v-for="q in sampleQuestions" :key="q" class="sample-tag" @click="fillAndRun(q)">{{ q }}</a-tag>
          </div>
        </a-card>
      </div>
    </div>

    <!-- ==================== 表白名单与枚举采样抽屉 ==================== -->
    <a-drawer
      v-model:open="wlDrawerOpen"
      :title="`表白名单与枚举样本 · ${currentDs?.name || ''}`"
      width="600px"
    >
      <a-alert
        type="info"
        show-icon
        class="mb-16"
        message="仅勾选的表会进入模型提示词与允许查询；未勾选的表在 SQL 执行前会被安全护栏直接拦截。枚举样本仅采样前 500 行内存去重，不扫描全表。"
      />
      <a-empty v-if="schemaTables.length === 0" description="尚未同步表结构，请先点击页面顶部「同步表结构」" />
      <div v-else class="wl-list">
        <div v-for="tbl in schemaTables" :key="tableKey(tbl)" class="wl-item">
          <div class="wl-item-head">
            <a-checkbox
              :checked="wlSelected.includes(tbl.table)"
              @change="(e: any) => toggleWlTable(tbl.table, e.target.checked)"
            >
              <strong>{{ tbl.schema ? `${tbl.schema}.` : '' }}{{ tbl.table }}</strong>
              <span v-if="tbl.comment" class="muted-text">（{{ tbl.comment }}）</span>
            </a-checkbox>
            <a-tag :color="wlSelected.includes(tbl.table) ? 'success' : 'default'">
              {{ wlSelected.includes(tbl.table) ? '允许问数' : '未授权' }}
            </a-tag>
          </div>
          <div class="wl-cols">
            <span v-for="col in (tbl.columns || []).slice(0, 10)" :key="col.name" class="col-pill">
              {{ col.name }}
              <span v-if="col.sampleValues?.length" class="sample-text">
                [{{ col.sampleValues.slice(0, 4).join('/') }}]
              </span>
            </span>
          </div>
        </div>
      </div>
      <template #footer>
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <span class="muted-text">已勾选 {{ wlSelected.length }} / {{ schemaTables.length }} 张表（留空表示暂不限制）</span>
          <a-space>
            <a-button @click="wlDrawerOpen = false">取消</a-button>
            <a-button type="primary" :loading="savingWl" @click="saveWhitelist">保存并采样枚举值</a-button>
          </a-space>
        </div>
      </template>
    </a-drawer>

    <!-- ==================== 配置只读数据源弹窗 ==================== -->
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
            :placeholder="dsForm.dbType === 'mysql' ? 'jdbc:mysql://127.0.0.1:3306/sales_db' : 'jdbc:postgresql://127.0.0.1:5432/haoz_work?currentSchema=knowledge'"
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

interface BiTurn {
  uid: string;
  question: string;
  matchedMetrics: any[];
  sql: string;
  editableSql: string;
  sqlExpanded: boolean;
  rerunning: boolean;
  autoCorrected: boolean;
  activeChartType: string;
  summary: string;
  columns: string[];
  rows: any[];
  durationMs: number;
  followUps: string[];
}

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const dsList = ref<any[]>([]);
const selectedDsId = ref('');
const approvedMetrics = ref<any[]>([]);
const queryLogs = ref<any[]>([]);

const syncingSchema = ref(false);
const querying = ref(false);
const questionInput = ref('');
const turns = ref<BiTurn[]>([]);

const chartEls = new Map<string, HTMLElement>();
const chartInstances = new Map<string, echarts.ECharts>();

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

// 白名单抽屉
const wlDrawerOpen = ref(false);
const savingWl = ref(false);
const wlSelected = ref<string[]>([]);

// 数据源弹窗
const dsModalOpen = ref(false);
const savingDs = ref(false);
const dsForm = reactive({
  name: '',
  dbType: 'postgresql',
  jdbcUrl: '',
  username: '',
  password: '',
});

const currentDs = computed(() => dsList.value.find((d) => d.id === selectedDsId.value) || null);
const schemaTables = computed<any[]>(() => currentDs.value?.tables || []);
const whitelistBadge = computed(() => {
  const total = schemaTables.value.length;
  const allowed = (currentDs.value?.allowedTables || []).length;
  return allowed > 0 ? `${allowed}/${total} 表` : `未限制/${total} 表`;
});

function tableKey(tbl: any) {
  return `${tbl.schema || ''}.${tbl.table}`;
}

function buildTableColumns(cols: string[]) {
  return (cols || []).map((col) => ({ title: col, dataIndex: col, key: col, ellipsis: true }));
}

function bindTurnChartEl(uid: string, el: HTMLElement | null) {
  if (el) {
    chartEls.set(uid, el);
  } else {
    chartEls.delete(uid);
  }
}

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
  resetConversation();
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

function onDsChange() {
  resetConversation();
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
    const dsRes = await openworkAdminApi.listBiDatasources(selectedOrgId.value);
    dsList.value = dsRes.data || [];
  } catch (e: any) {
    message.error(e?.message || '同步表结构失败');
  } finally {
    syncingSchema.value = false;
  }
}

function openWhitelistDrawer() {
  wlSelected.value = [...(currentDs.value?.allowedTables || [])];
  wlDrawerOpen.value = true;
}

function toggleWlTable(tableName: string, checked: boolean) {
  if (checked && !wlSelected.value.includes(tableName)) {
    wlSelected.value.push(tableName);
  } else if (!checked) {
    wlSelected.value = wlSelected.value.filter((t) => t !== tableName);
  }
}

async function saveWhitelist() {
  if (!selectedDsId.value) return;
  savingWl.value = true;
  try {
    await openworkAdminApi.saveBiAllowedTables(selectedOrgId.value, selectedDsId.value, wlSelected.value);
    message.success('白名单已保存并完成枚举样本刷新');
    wlDrawerOpen.value = false;
    const dsRes = await openworkAdminApi.listBiDatasources(selectedOrgId.value);
    dsList.value = dsRes.data || [];
  } catch (e: any) {
    message.error(e?.message || '保存白名单失败');
  } finally {
    savingWl.value = false;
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

function resetConversation() {
  chartInstances.forEach((inst) => inst.dispose());
  chartInstances.clear();
  chartEls.clear();
  turns.value = [];
}

async function runNaturalQuery() {
  if (!selectedDsId.value) {
    message.warning('请先配置并选择一个只读数据源');
    return;
  }
  const q = questionInput.value.trim();
  if (!q) {
    message.warning('请输入要查询的数据问题');
    return;
  }
  querying.value = true;
  try {
    const history = turns.value.slice(-3).map((t) => ({
      question: t.question,
      sql: t.sql,
      summary: t.summary,
    }));
    const res = await openworkAdminApi.queryBi(selectedOrgId.value, {
      datasourceId: selectedDsId.value,
      question: q,
      history,
    });
    questionInput.value = '';
    await appendTurn(res.data);
    refreshLogs();
  } catch (e: any) {
    message.error(e?.message || '问数失败');
  } finally {
    querying.value = false;
  }
}

async function runManualSqlForTurn(turn: BiTurn) {
  if (!selectedDsId.value || !turn.editableSql.trim()) return;
  turn.rerunning = true;
  try {
    const res = await openworkAdminApi.executeBiManualSql(selectedOrgId.value, {
      datasourceId: selectedDsId.value,
      sql: turn.editableSql.trim(),
      question: turn.question,
    });
    const d = res.data || {};
    turn.sql = d.sql || turn.editableSql;
    turn.editableSql = turn.sql;
    turn.summary = d.summary || '';
    turn.columns = d.columns || [];
    turn.rows = d.rows || [];
    turn.durationMs = d.durationMs || 0;
    turn.activeChartType = d.recommendedChart || turn.activeChartType;
    await nextTick();
    renderTurnChart(turn);
    refreshLogs();
    message.success('已按修改后的只读 SQL 重跑完成');
  } catch (e: any) {
    message.error(e?.message || 'SQL 执行失败');
  } finally {
    turn.rerunning = false;
  }
}

async function appendTurn(data: any) {
  const turn: BiTurn = reactive({
    uid: `t_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
    question: data?.question || '',
    matchedMetrics: data?.matchedMetrics || [],
    sql: data?.sql || '',
    editableSql: data?.sql || '',
    sqlExpanded: false,
    rerunning: false,
    autoCorrected: Boolean(data?.autoCorrected),
    activeChartType: data?.recommendedChart || 'table',
    summary: data?.summary || '',
    columns: data?.columns || [],
    rows: data?.rows || [],
    durationMs: data?.durationMs || 0,
    followUps: data?.followUps || [],
  });
  turns.value.push(turn);
  await nextTick();
  renderTurnChart(turn);
}

async function renderTurnChart(turn: BiTurn) {
  await nextTick();
  const existing = chartInstances.get(turn.uid);
  if (turn.activeChartType === 'table' || turn.activeChartType === 'kpi') {
    if (existing) {
      existing.dispose();
      chartInstances.delete(turn.uid);
    }
    return;
  }
  const el = chartEls.get(turn.uid);
  if (!el) return;
  let inst = existing;
  if (!inst) {
    inst = echarts.init(el);
    chartInstances.set(turn.uid, inst);
  }
  const cols = turn.columns || [];
  const rows = turn.rows || [];
  if (cols.length < 2 || rows.length === 0) {
    inst.clear();
    return;
  }
  const xCol = cols[0];
  const yCol = cols.find((c, idx) => idx > 0 && typeof rows[0][c] === 'number') || cols[1];
  const xData = rows.map((r) => String(r[xCol] ?? ''));
  const yData = rows.map((r) => Number(r[yCol] ?? 0));

  if (turn.activeChartType === 'pie') {
    inst.setOption(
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
  if (turn.activeChartType === 'hbar') {
    inst.setOption(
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
  const isLine = turn.activeChartType === 'line';
  inst.setOption(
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

async function refreshLogs() {
  if (!selectedOrgId.value) return;
  try {
    const res = await openworkAdminApi.listBiLogs(selectedOrgId.value, 20);
    queryLogs.value = res.data || [];
  } catch {
    // ignore
  }
}

function exportCsv(turn: BiTurn) {
  if (!turn.columns?.length) return;
  const escape = (v: any) => `"${String(v ?? '').replace(/"/g, '""')}"`;
  const lines = [
    turn.columns.map(escape).join(','),
    ...turn.rows.map((r) => turn.columns.map((c) => escape(r[c])).join(',')),
  ];
  const blob = new Blob(['\uFEFF' + lines.join('\n')], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `chatbi_${Date.now()}.csv`;
  a.click();
  URL.revokeObjectURL(url);
}

function onResize() {
  chartInstances.forEach((inst) => inst.resize());
}

onMounted(() => {
  initPage();
  window.addEventListener('resize', onResize);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize);
  resetConversation();
});
</script>

<style scoped lang="less">
.bi-page { padding: 4px 0 24px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; flex-wrap: wrap; }
.page-title { margin: 0; font-size: 20px; font-weight: 600; }
.page-desc { margin: 4px 0 0; font-size: 13px; color: #6b7280; }
.bi-layout { display: grid; grid-template-columns: 290px 1fr; gap: 16px; @media (max-width: 1024px) { grid-template-columns: 1fr; } }
.side-card, .ask-card, .result-card, .empty-result-card { border-radius: 12px; }
.mb-12 { margin-bottom: 12px; }
.mb-16 { margin-bottom: 16px; }
.turns-stack { display: flex; flex-direction: column; gap: 16px; }
.turn-badge { display: inline-block; padding: 2px 8px; border-radius: 999px; background: #111827; color: #fff; font-size: 11px; font-weight: 600; }
.metric-quick-list, .log-list { display: flex; flex-direction: column; gap: 8px; max-height: 280px; overflow-y: auto; }
.metric-quick-item, .log-item { border: 1px solid var(--hw-border, #e5e7eb); border-radius: 8px; padding: 8px 10px; cursor: pointer; &:hover { border-color: #2563eb; } }
.mq-top { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
.mq-name { font-weight: 600; font-size: 13px; }
.mq-no { font-size: 11px; color: #6b7280; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.mq-def { font-size: 12px; color: #4b5563; margin-top: 2px; }
.mq-formula { font-size: 11px; color: #4f46e5; margin-top: 2px; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
.log-q { font-size: 12px; font-weight: 500; margin-bottom: 4px; }
.log-meta { display: flex; justify-content: space-between; align-items: center; }
.context-strip { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.ask-row { display: flex; gap: 10px; }
.sample-row { margin-top: 10px; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.sample-tag { cursor: pointer; }
.res-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 10px; }
.res-title { font-size: 15px; font-weight: 600; }
.res-summary { padding: 10px 14px; border-radius: 8px; background: rgba(37, 99, 235, 0.05); color: #1f2937; font-size: 13px; margin-bottom: 12px; }
.sql-box { margin-bottom: 14px; }
.sql-toggle { padding-left: 0; }
.sql-editor-wrap { margin-top: 6px; padding: 10px; border: 1px solid var(--hw-border, #e5e7eb); border-radius: 8px; background: #f8fafc; }
.sql-textarea { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 12px; }
.sql-actions { margin-top: 8px; display: flex; justify-content: space-between; align-items: center; gap: 8px; flex-wrap: wrap; }
.viz-stage { min-height: 280px; }
.bi-chart-canvas { width: 100%; height: 340px; }
.kpi-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 12px; padding: 12px 0; }
.kpi-card { border: 1px solid var(--hw-border, #e5e7eb); border-radius: 10px; padding: 16px; background: var(--hw-surface, #ffffff); }
.kpi-label { font-size: 12px; color: #6b7280; }
.kpi-val { margin-top: 6px; font-size: 26px; font-weight: 700; color: #111827; }
.followup-row { margin-top: 14px; padding-top: 12px; border-top: 1px solid var(--hw-border, #f3f4f6); display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.wl-list { display: flex; flex-direction: column; gap: 10px; }
.wl-item { border: 1px solid var(--hw-border, #e5e7eb); border-radius: 8px; padding: 10px 12px; }
.wl-item-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.wl-cols { margin-top: 6px; display: flex; flex-wrap: wrap; gap: 6px; }
.col-pill { font-size: 11px; padding: 2px 7px; border-radius: 4px; background: #f3f4f6; color: #374151; }
.sample-text { color: #2563eb; margin-left: 3px; }
.muted-text { font-size: 12px; color: #6b7280; }
</style>
