<!--
  * 图谱与指标中心（Phase 2）
  * 上半区：ECharts 4 层语义交互图谱（L1 业务域 / L2 文档 / L3 指标实体 / L4 物理表字段，支持 3~4 跳递归子图检索与人工纠偏）
  * 下半区：企业指标审核台账（口径公式审校、物理表绑定与一键发布生效）
-->
<template>
  <div class="gm-page">
    <div class="page-head">
      <div>
        <h1 class="page-title">图谱与指标中心</h1>
        <p class="page-desc">从知识库文档梳理“业务域 → 文档 → 指标口径 → 业务表”4 层关系，审校通过后的指标会自动约束智能问数 SQL 口径</p>
      </div>
      <a-space wrap>
        <a-select v-model:value="selectedOrgId" style="width: 220px" placeholder="选择组织" @change="onOrgChange">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }}
          </a-select-option>
        </a-select>
        <a-select v-model:value="selectedKbId" style="width: 220px" placeholder="选择知识库" @change="loadGraphAndMetrics">
          <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
            {{ kb.name }}
          </a-select-option>
        </a-select>
        <a-button type="primary" :loading="extracting" :disabled="!selectedKbId" @click="handleExtract">
          一键抽取图谱 & 提炼指标
        </a-button>
      </a-space>
    </div>

    <!-- 文档变动导致图谱待更新提醒 -->
    <a-alert
      v-if="graphStatus === 'stale'"
      type="warning"
      show-icon
      class="mb-16"
      message="当前知识库近期有文档增删变动，图谱和候选指标可能已滞后，建议重新抽取同步"
    >
      <template #action>
        <a-button size="small" type="primary" :loading="extracting" @click="handleExtract">立即重跑同步</a-button>
      </template>
    </a-alert>

    <!-- ==================== 上半区：4 层语义交互图谱 ==================== -->
    <a-card :bordered="false" class="section-card mb-16">
      <div class="graph-toolbar">
        <div class="legend-row">
          <span class="legend-item"><i class="dot l1" />L1 业务域</span>
          <span class="legend-item"><i class="dot l2" />L2 文档</span>
          <span class="legend-item"><i class="dot l3" />L3 指标/实体</span>
          <span class="legend-item"><i class="dot l4" />L4 业务表</span>
          <span class="muted-text">（{{ graphNodes.length }} 节点 / {{ graphEdges.length }} 关系）</span>
        </div>
        <a-space wrap>
          <a-segmented
            v-model:value="graphLayoutMode"
            :options="[
              { label: '4 层分层图', value: 'layered' },
              { label: '力导向图', value: 'force' },
            ]"
            @change="renderGraphChart"
          />
          <a-input
            v-model:value="graphKeyword"
            placeholder="输入节点词查 3~4 跳关联路径"
            allow-clear
            style="width: 220px"
            @pressEnter="loadGraph"
          />
          <a-select v-model:value="maxHops" style="width: 96px" @change="loadGraph">
            <a-select-option :value="2">2 跳</a-select-option>
            <a-select-option :value="3">3 跳</a-select-option>
            <a-select-option :value="4">4 跳</a-select-option>
          </a-select>
          <a-button @click="loadGraph">路径定位</a-button>
          <a-button v-if="graphKeyword" @click="resetGraphSearch">看全图</a-button>
          <a-button :disabled="!selectedKbId" @click="openNodeModal">+ 新增节点</a-button>
          <a-button :disabled="graphNodes.length < 2" @click="openEdgeModal">+ 新增关系</a-button>
        </a-space>
      </div>

      <div class="graph-stage">
        <a-spin :spinning="loadingGraph">
          <div v-if="graphNodes.length === 0 && !loadingGraph" class="graph-empty">
            <a-empty description="当前知识库尚未抽取图谱，请先上传文档并点击右上角「一键抽取图谱 & 提炼指标」" />
          </div>
          <div v-show="graphNodes.length > 0" ref="chartRef" class="graph-canvas" />
        </a-spin>

        <!-- 选中节点浮动详情卡 -->
        <div v-if="selectedNode" class="node-inspector">
          <div class="ins-head">
            <a-tag :color="layerTagColor(selectedNode.layer)">L{{ selectedNode.layer }} · {{ layerLabel(selectedNode.layer) }}</a-tag>
            <a-button type="text" size="small" @click="selectedNode = null">关闭</a-button>
          </div>
          <div class="ins-title">{{ selectedNode.name }}</div>
          <div class="ins-desc">{{ selectedNode.description || '暂无描述' }}</div>
          <div class="ins-foot">
            <a-popconfirm title="删除该节点及其关联边？" ok-text="删除" cancel-text="取消" @confirm="handleDeleteNode(selectedNode)">
              <a-button type="link" danger size="small">删除节点</a-button>
            </a-popconfirm>
          </div>
        </div>
      </div>
    </a-card>

    <!-- ==================== 下半区：企业指标审核台账 ==================== -->
    <a-card :bordered="false" class="section-card">
      <div class="metric-toolbar">
        <a-space wrap>
          <span class="block-title">企业指标审核台账</span>
          <a-segmented
            v-model:value="metricStatusFilter"
            :options="[
              { label: '全部', value: 'all' },
              { label: '待审核', value: 'draft' },
              { label: '已生效', value: 'approved' },
              { label: '已归档', value: 'archived' },
            ]"
            @change="loadMetrics"
          />
          <a-input
            v-model:value="metricKeyword"
            placeholder="搜索指标名、编码或口径"
            allow-clear
            style="width: 220px"
            @pressEnter="loadMetrics"
          />
          <a-button @click="loadMetrics">查询</a-button>
        </a-space>
        <a-button type="primary" :disabled="!selectedOrgId" @click="openMetricModal(null)">+ 手工新增指标</a-button>
      </div>

      <a-table
        :data-source="metricList"
        :columns="metricColumns"
        :loading="loadingMetrics"
        row-key="id"
        size="middle"
        :pagination="{ pageSize: 10, showSizeChanger: false }"
      >
        <template #bodyCell="{ record, column }">
          <template v-if="column.key === 'name'">
            <div class="m-name">{{ record.name }}</div>
            <div class="m-sub">{{ record.metricNo }} · <code>{{ record.code }}</code></div>
            <div v-if="record.aliases?.length" style="margin-top: 4px; display: flex; gap: 4px; flex-wrap: wrap;">
              <a-tag v-for="a in record.aliases" :key="a" color="purple" size="small">{{ a }}</a-tag>
            </div>
          </template>
          <template v-else-if="column.key === 'definition'">
            <div class="m-def">{{ record.definition }}</div>
            <div v-if="record.formulaExpr" class="m-formula">公式：<code>{{ record.formulaExpr }}</code></div>
          </template>
          <template v-else-if="column.key === 'binding'">
            <a-tag v-if="record.tableName" color="geekblue">{{ record.tableName }}</a-tag>
            <span v-else class="muted-text">未绑定业务表</span>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag v-if="record.status === 'approved'" color="success">已生效</a-tag>
            <a-tag v-else-if="record.status === 'draft'" color="warning">待审核</a-tag>
            <a-tag v-else color="default">已归档</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space size="small">
              <a-button type="link" size="small" @click="openMetricModal(record)">审校/绑定</a-button>
              <a-button
                v-if="record.status !== 'approved'"
                type="link"
                size="small"
                @click="changeMetricStatus(record, 'approved')"
              >
                发布生效
              </a-button>
              <a-popconfirm title="确认删除该指标？" ok-text="删除" cancel-text="取消" @confirm="handleDeleteMetric(record)">
                <a-button type="link" danger size="small">删除</a-button>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新增节点弹窗 -->
    <a-modal v-model:open="nodeModalOpen" title="人工新增图谱节点" :confirm-loading="savingNode" @ok="submitNode">
      <a-form :model="nodeForm" layout="vertical">
        <a-form-item label="所属层级" required>
          <a-select v-model:value="nodeForm.layer">
            <a-select-option :value="1">L1 业务域</a-select-option>
            <a-select-option :value="2">L2 文档条款</a-select-option>
            <a-select-option :value="3">L3 业务指标 / 实体</a-select-option>
            <a-select-option :value="4">L4 物理表字段</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="节点名称" required>
          <a-input v-model:value="nodeForm.name" placeholder="例如：华东大区、净销售额、dws_sales_order_day" />
        </a-form-item>
        <a-form-item label="语义说明">
          <a-textarea v-model:value="nodeForm.description" :rows="3" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新增关系弹窗 -->
    <a-modal v-model:open="edgeModalOpen" title="人工新增图谱关系" :confirm-loading="savingEdge" @ok="submitEdge">
      <a-form :model="edgeForm" layout="vertical">
        <a-form-item label="起点节点" required>
          <a-select v-model:value="edgeForm.sourceNodeId" show-search option-filter-prop="label" :options="nodeOptions" />
        </a-form-item>
        <a-form-item label="关系类型" required>
          <a-select v-model:value="edgeForm.relationType">
            <a-select-option value="contains">contains（包含）</a-select-option>
            <a-select-option value="defines">defines（定义）</a-select-option>
            <a-select-option value="depends_on">depends_on（依赖）</a-select-option>
            <a-select-option value="relates_to">relates_to（关联）</a-select-option>
            <a-select-option value="maps_to">maps_to（映射到表字段）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="终点节点" required>
          <a-select v-model:value="edgeForm.targetNodeId" show-search option-filter-prop="label" :options="nodeOptions" />
        </a-form-item>
        <a-form-item label="关系依据说明">
          <a-input v-model:value="edgeForm.evidence" placeholder="例如：财务核算口径第 3 条规定" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 指标审校与物理表绑定弹窗 -->
    <a-modal
      v-model:open="metricModalOpen"
      :title="editingMetric ? '审校指标与绑定业务表' : '手工新增企业指标'"
      :confirm-loading="savingMetric"
      width="620px"
      @ok="submitMetric"
    >
      <a-form :model="metricForm" layout="vertical">
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="指标中文名称" required>
              <a-input v-model:value="metricForm.name" placeholder="例如：净销售额" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="指标英文编码">
              <a-input v-model:value="metricForm.code" placeholder="例如：net_sales_amount" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="所属业务域">
              <a-input v-model:value="metricForm.domainName" placeholder="例如：销售经营" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="审校状态">
              <a-select v-model:value="metricForm.status">
                <a-select-option value="draft">待审核（草稿）</a-select-option>
                <a-select-option value="approved">已生效（供智能问数引用）</a-select-option>
                <a-select-option value="archived">已归档</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="同义词 / 口语别名（逗号分隔，智能问数自动匹配）">
          <a-input v-model:value="metricForm.aliasesText" placeholder="例如：GMV, 有效营收, 实收金额" />
        </a-form-item>
        <a-form-item label="业务口径与排除条件" required>
          <a-textarea v-model:value="metricForm.definition" :rows="2" placeholder="说明统计口径、排除条件（如剔除已退货订单）" />
        </a-form-item>
        <a-form-item label="SQL 计算公式（可选）">
          <a-input v-model:value="metricForm.formulaExpr" placeholder="例如：SUM(pay_amount - refund_amount)" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="绑定物理业务表名">
              <a-input v-model:value="metricForm.tableName" placeholder="例如：dws_sales_order_day" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="支持分析维度（逗号分隔）">
              <a-input v-model:value="metricForm.dimensionsText" placeholder="例如：月份,大区,产品线" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import * as echarts from 'echarts';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const kbList = ref<any[]>([]);
const selectedKbId = ref('');

const loadingGraph = ref(false);
const extracting = ref(false);
const graphStatus = ref('idle');
const graphLayoutMode = ref<'layered' | 'force'>('layered');
const graphKeyword = ref('');
const maxHops = ref(3);
const graphNodes = ref<any[]>([]);
const graphEdges = ref<any[]>([]);
const selectedNode = ref<any | null>(null);

const chartRef = ref<HTMLElement | null>(null);
let chartInstance: echarts.ECharts | null = null;

// 指标台账
const loadingMetrics = ref(false);
const metricList = ref<any[]>([]);
const metricStatusFilter = ref('all');
const metricKeyword = ref('');

const metricColumns = [
  { title: '指标名称 / 编号', key: 'name', width: 220 },
  { title: '业务域', dataIndex: 'domainName', width: 120 },
  { title: '业务口径与计算公式', key: 'definition' },
  { title: '绑定业务表', key: 'binding', width: 160 },
  { title: '状态', key: 'status', width: 100 },
  { title: '操作', key: 'action', width: 190 },
];

// 弹窗状态
const nodeModalOpen = ref(false);
const savingNode = ref(false);
const nodeForm = reactive({ layer: 3, name: '', description: '' });

const edgeModalOpen = ref(false);
const savingEdge = ref(false);
const edgeForm = reactive({ sourceNodeId: '', targetNodeId: '', relationType: 'relates_to', evidence: '' });

const metricModalOpen = ref(false);
const savingMetric = ref(false);
const editingMetric = ref<any | null>(null);
const metricForm = reactive({
  name: '',
  code: '',
  aliasesText: '',
  domainName: '',
  definition: '',
  formulaExpr: '',
  tableName: '',
  dimensionsText: '',
  status: 'approved',
});

const nodeOptions = computed(() =>
  graphNodes.value.map((n) => ({ label: `[L${n.layer}] ${n.name}`, value: n.id }))
);

const LAYER_COLORS: Record<number, string> = {
  1: '#2563eb',
  2: '#059669',
  3: '#d97706',
  4: '#7c3aed',
};

function layerLabel(layer: number) {
  return ({ 1: '业务域', 2: '文档条款', 3: '业务指标/实体', 4: '物理表字段' } as Record<number, string>)[layer] || '节点';
}

function layerTagColor(layer: number) {
  return ({ 1: 'blue', 2: 'green', 3: 'orange', 4: 'purple' } as Record<number, string>)[layer] || 'default';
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
  selectedKbId.value = '';
  graphNodes.value = [];
  graphEdges.value = [];
  selectedNode.value = null;
  if (!selectedOrgId.value) return;
  const [kbRes] = await Promise.all([openworkAdminApi.listKbs(selectedOrgId.value), loadMetrics()]);
  kbList.value = kbRes.data || [];
  if (kbList.value.length > 0) {
    selectedKbId.value = kbList.value[0].id;
    await loadGraphAndMetrics();
  }
}

async function loadGraphAndMetrics() {
  await Promise.all([loadGraph(), loadMetrics()]);
}

async function loadGraph() {
  if (!selectedOrgId.value || !selectedKbId.value) return;
  loadingGraph.value = true;
  selectedNode.value = null;
  try {
    const res = await openworkAdminApi.getKbGraph(selectedOrgId.value, selectedKbId.value, {
      keyword: graphKeyword.value.trim() || undefined,
      maxHops: maxHops.value,
    });
    const data = res.data || {};
    graphStatus.value = data.graphStatus || 'idle';
    graphNodes.value = data.nodes || [];
    graphEdges.value = data.edges || [];
    await nextTick();
    renderGraphChart();
  } catch (e: any) {
    message.error(e?.message || '加载图谱失败');
  } finally {
    loadingGraph.value = false;
  }
}

function resetGraphSearch() {
  graphKeyword.value = '';
  loadGraph();
}

async function handleExtract() {
  if (!selectedOrgId.value || !selectedKbId.value) return;
  extracting.value = true;
  try {
    const res = await openworkAdminApi.extractKbGraph(selectedOrgId.value, selectedKbId.value);
    const d = res.data || {};
    message.success(`抽取完成：${d.nodeCount ?? 0} 个节点、${d.edgeCount ?? 0} 条关系，新提炼 ${d.metricsCreated ?? 0} 条候选指标`);
    await loadGraphAndMetrics();
  } catch (e: any) {
    message.error(e?.message || '图谱抽取失败');
  } finally {
    extracting.value = false;
  }
}

function renderGraphChart() {
  if (!chartRef.value) return;
  if (!chartInstance) {
    chartInstance = echarts.init(chartRef.value);
    chartInstance.on('click', (params: any) => {
      if (params.dataType === 'node' && params.data?.raw) {
        selectedNode.value = params.data.raw;
      }
    });
  }

  const isLayered = graphLayoutMode.value === 'layered';
  const layerBuckets: Record<number, any[]> = { 1: [], 2: [], 3: [], 4: [] };
  graphNodes.value.forEach((n) => {
    const l = Math.max(1, Math.min(4, Number(n.layer) || 3));
    layerBuckets[l].push(n);
  });

  const nodes = graphNodes.value.map((n) => {
    const layer = Math.max(1, Math.min(4, Number(n.layer) || 3));
    const bucket = layerBuckets[layer];
    const idxInLayer = bucket.indexOf(n);
    const totalInLayer = Math.max(1, bucket.length);
    const xPos = isLayered ? (layer - 1) * 260 + 120 : undefined;
    const yPos = isLayered ? ((idxInLayer + 1) * 420) / (totalInLayer + 1) : undefined;
    return {
      id: n.id,
      name: n.name,
      x: xPos,
      y: yPos,
      symbolSize: n.isSeed ? 44 : n.layer === 1 ? 40 : n.layer === 3 ? 34 : 30,
      itemStyle: {
        color: LAYER_COLORS[n.layer] || '#475569',
        borderColor: n.isSeed ? '#111827' : '#ffffff',
        borderWidth: n.isSeed ? 3 : 1.5,
      },
      label: {
        show: true,
        position: 'bottom',
        fontSize: 12,
        color: '#1f2937',
      },
      raw: n,
    };
  });

  const edges = graphEdges.value.map((e) => ({
    source: e.source,
    target: e.target,
    label: {
      show: true,
      formatter: e.relationType,
      fontSize: 10,
      color: '#6b7280',
    },
    lineStyle: {
      color: '#cbd5e1',
      width: 1.5,
      curveness: isLayered ? 0.08 : 0.12,
    },
    raw: e,
  }));

  chartInstance.setOption(
    {
      tooltip: {
        formatter: (p: any) => {
          if (p.dataType === 'node' && p.data?.raw) {
            const r = p.data.raw;
            return `<b>[L${r.layer} ${layerLabel(r.layer)}] ${r.name}</b><br/>${r.description || '无说明'}`;
          }
          if (p.dataType === 'edge' && p.data?.raw) {
            return `<b>关系：${p.data.raw.relationType}</b><br/>${p.data.raw.evidence || ''}`;
          }
          return '';
        },
      },
      series: [
        {
          type: 'graph',
          layout: isLayered ? 'none' : 'force',
          roam: true,
          draggable: true,
          center: isLayered ? undefined : ['50%', '50%'],
          zoom: 1,
          edgeSymbol: ['none', 'arrow'],
          edgeSymbolSize: [4, 8],
          force: isLayered
            ? undefined
            : {
                repulsion: 260,
                gravity: 0.12,
                edgeLength: [80, 140],
                layoutAnimation: false,
              },
          data: nodes,
          links: edges,
          emphasis: {
            focus: 'adjacency',
          },
        },
      ],
    },
    true
  );
  chartInstance.resize();
}

function openNodeModal() {
  Object.assign(nodeForm, { layer: 3, name: '', description: '' });
  nodeModalOpen.value = true;
}

async function submitNode() {
  if (!nodeForm.name.trim()) {
    message.warning('请填写节点名称');
    return;
  }
  savingNode.value = true;
  try {
    await openworkAdminApi.createKbGraphNode(selectedOrgId.value, selectedKbId.value, { ...nodeForm });
    message.success('节点已添加');
    nodeModalOpen.value = false;
    await loadGraph();
  } catch (e: any) {
    message.error(e?.message || '添加节点失败');
  } finally {
    savingNode.value = false;
  }
}

async function handleDeleteNode(node: any) {
  try {
    await openworkAdminApi.deleteKbGraphNode(selectedOrgId.value, selectedKbId.value, node.id);
    message.success('节点已删除');
    selectedNode.value = null;
    await loadGraph();
  } catch (e: any) {
    message.error(e?.message || '删除节点失败');
  }
}

function openEdgeModal() {
  Object.assign(edgeForm, { sourceNodeId: '', targetNodeId: '', relationType: 'relates_to', evidence: '' });
  edgeModalOpen.value = true;
}

async function submitEdge() {
  if (!edgeForm.sourceNodeId || !edgeForm.targetNodeId) {
    message.warning('请选择起点和终点节点');
    return;
  }
  savingEdge.value = true;
  try {
    await openworkAdminApi.createKbGraphEdge(selectedOrgId.value, selectedKbId.value, { ...edgeForm });
    message.success('关系已添加');
    edgeModalOpen.value = false;
    await loadGraph();
  } catch (e: any) {
    message.error(e?.message || '添加关系失败');
  } finally {
    savingEdge.value = false;
  }
}

// ---------- 企业指标库 ----------
async function loadMetrics() {
  if (!selectedOrgId.value) return;
  loadingMetrics.value = true;
  try {
    const res = await openworkAdminApi.listKbMetrics(selectedOrgId.value, {
      kbId: selectedKbId.value || undefined,
      status: metricStatusFilter.value,
      keyword: metricKeyword.value || undefined,
    });
    metricList.value = res.data || [];
  } catch (e: any) {
    message.error(e?.message || '加载指标列表失败');
  } finally {
    loadingMetrics.value = false;
  }
}

function openMetricModal(record: any | null) {
  editingMetric.value = record;
  if (record) {
    Object.assign(metricForm, {
      name: record.name || '',
      code: record.code || '',
      aliasesText: Array.isArray(record.aliases) ? record.aliases.join(', ') : '',
      domainName: record.domainName || '',
      definition: record.definition || '',
      formulaExpr: record.formulaExpr || '',
      tableName: record.tableName || '',
      dimensionsText: Array.isArray(record.dimensions) ? record.dimensions.join(',') : '',
      status: record.status || 'draft',
    });
  } else {
    Object.assign(metricForm, {
      name: '',
      code: '',
      aliasesText: '',
      domainName: '',
      definition: '',
      formulaExpr: '',
      tableName: '',
      dimensionsText: '月份,大区',
      status: 'approved',
    });
  }
  metricModalOpen.value = true;
}

async function submitMetric() {
  if (!metricForm.name.trim() || !metricForm.definition.trim()) {
    message.warning('请填写指标名称与业务口径');
    return;
  }
  savingMetric.value = true;
  try {
    const dimensions = metricForm.dimensionsText
      .split(/[,，]/)
      .map((s) => s.trim())
      .filter(Boolean);
    const aliases = metricForm.aliasesText
      .split(/[,，、]/)
      .map((s) => s.trim())
      .filter(Boolean);
    const payload = {
      kbId: selectedKbId.value || undefined,
      name: metricForm.name.trim(),
      code: metricForm.code.trim() || undefined,
      aliases,
      domainName: metricForm.domainName.trim() || undefined,
      definition: metricForm.definition.trim(),
      formulaExpr: metricForm.formulaExpr.trim() || undefined,
      tableName: metricForm.tableName.trim() || undefined,
      dimensions,
      status: metricForm.status,
    };
    if (editingMetric.value) {
      await openworkAdminApi.updateKbMetric(selectedOrgId.value, editingMetric.value.id, payload);
      message.success('指标已更新');
    } else {
      await openworkAdminApi.createKbMetric(selectedOrgId.value, payload);
      message.success('指标已新增');
    }
    metricModalOpen.value = false;
    await loadGraphAndMetrics();
  } catch (e: any) {
    message.error(e?.message || '保存指标失败');
  } finally {
    savingMetric.value = false;
  }
}

async function changeMetricStatus(record: any, status: string) {
  try {
    await openworkAdminApi.updateKbMetricStatus(selectedOrgId.value, record.id, status);
    message.success('指标状态已更新');
    await loadGraphAndMetrics();
  } catch (e: any) {
    message.error(e?.message || '更新状态失败');
  }
}

async function handleDeleteMetric(record: any) {
  try {
    await openworkAdminApi.deleteKbMetric(selectedOrgId.value, record.id);
    message.success('已删除指标');
    await loadMetrics();
  } catch (e: any) {
    message.error(e?.message || '删除失败');
  }
}

function onResize() {
  chartInstance?.resize();
}

onMounted(() => {
  initPage();
  window.addEventListener('resize', onResize);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize);
  chartInstance?.dispose();
  chartInstance = null;
});
</script>

<style scoped lang="less">
.gm-page {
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

.section-card {
  border-radius: 12px;
}

.mb-16 {
  margin-bottom: 16px;
}

.graph-toolbar,
.metric-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.legend-row {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12px;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  display: inline-block;

  &.l1 { background: #2563eb; }
  &.l2 { background: #059669; }
  &.l3 { background: #d97706; }
  &.l4 { background: #7c3aed; }
}

.graph-stage {
  position: relative;
  min-height: 360px;
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  background: radial-gradient(circle at 20% 20%, rgba(37, 99, 235, 0.03), transparent 60%);
}

.graph-canvas {
  width: 100%;
  height: 390px;
}

.graph-empty {
  padding: 72px 24px;
}

.node-inspector {
  position: absolute;
  top: 14px;
  right: 14px;
  width: 260px;
  background: var(--hw-surface, #ffffff);
  border: 1px solid var(--hw-border, #e5e7eb);
  border-radius: 10px;
  padding: 12px 14px;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.08);
}

.ins-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.ins-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 4px;
}

.ins-desc {
  font-size: 12px;
  color: #4b5563;
  line-height: 1.5;
}

.ins-foot {
  margin-top: 8px;
  text-align: right;
}

.block-title {
  font-size: 15px;
  font-weight: 600;
}

.muted-text {
  font-size: 12px;
  color: #6b7280;
}

.m-name {
  font-weight: 600;
}

.m-sub {
  font-size: 12px;
  color: #6b7280;
}

.m-def {
  font-size: 13px;
}

.m-formula {
  margin-top: 4px;
  font-size: 12px;
  color: #4f46e5;
}
</style>
