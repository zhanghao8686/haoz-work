<!--
  * Haoz Work 企业控制台首页（真实数据驱动的 AI 网关与治理总览）
-->
<template>
  <div class="haoz-dashboard">
    <!-- 顶部欢迎与组织选择器 -->
    <div class="dash-header">
      <div>
        <h1 class="dash-title">企业 AI 网关运行总览</h1>
        <p class="dash-subtitle">实时汇聚组织成员、上游模型提供商、近 30 天 Token 计量与待审批安全事项</p>
      </div>
      <div class="dash-actions">
        <a-select
          v-model:value="selectedOrgId"
          style="width: 220px"
          placeholder="选择组织"
          :loading="orgLoading"
          @change="loadOrgDashboard"
        >
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>
        <a-button :loading="loading" @click="loadOrgDashboard">刷新数据</a-button>
        <a-button type="primary" @click="goToMenu('provider')">配置模型提供商</a-button>
      </div>
    </div>

    <!-- 4 张高质感 KPI 指标卡（带 Squircle / 暗夜玻璃微光 Phosphor 图标底托） -->
    <a-row :gutter="[16, 16]" class="kpi-row">
      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">近 30 天总 Token 消耗</span>
            <span class="kpi-icon-box tone-indigo">
              <PhChartLineUp :size="18" weight="duotone" />
            </span>
          </div>
          <div class="kpi-value">{{ formatNumber(usageSummary.totalTokens) }}</div>
          <div class="kpi-foot">
            <span class="pill pill-info">{{ formatNumber(usageSummary.totalRequests) }} 次推理请求</span>
          </div>
        </div>
      </a-col>

      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">上游提供商 / 已发布模型</span>
            <span class="kpi-icon-box tone-emerald">
              <PhCpu :size="18" weight="duotone" />
            </span>
          </div>
          <div class="kpi-value">{{ providerList.length }} / {{ publishedModelCount }}</div>
          <div class="kpi-foot">
            <span class="pill pill-ok">{{ enabledProviderCount }} 个提供商在线</span>
          </div>
        </div>
      </a-col>

      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">组织总数 / 当前成员</span>
            <span class="kpi-icon-box tone-violet">
              <PhBuildings :size="18" weight="duotone" />
            </span>
          </div>
          <div class="kpi-value">{{ orgList.length }} / {{ memberCount }}</div>
          <div class="kpi-foot">
            <span class="kpi-muted">{{ currentOrgName }}</span>
          </div>
        </div>
      </a-col>

      <a-col :xs="24" :sm="12" :lg="6">
        <div class="kpi-card">
          <div class="kpi-top">
            <span class="kpi-label">待审批安全与提额事项</span>
            <span class="kpi-icon-box tone-amber">
              <PhShieldCheck :size="18" weight="duotone" />
            </span>
          </div>
          <div class="kpi-value">{{ pendingResetCount + pendingApprovalCount }}</div>
          <div class="kpi-foot">
            <span :class="pendingResetCount + pendingApprovalCount > 0 ? 'pill pill-warn' : 'pill pill-ok'">
              提额 {{ pendingResetCount }} · 工具审批 {{ pendingApprovalCount }}
            </span>
          </div>
        </div>
      </a-col>
    </a-row>

    <!-- 下方双栏：左侧上游提供商表 + 用量分布，右侧快捷治理入口 + 近期审计动态 -->
    <a-row :gutter="[16, 16]">
      <a-col :xs="24" :lg="15">
        <a-card :bordered="false" class="section-card" title="已接入上游模型提供商">
          <template #extra>
            <a-button type="link" size="small" @click="goToMenu('provider')">进入网关管理 →</a-button>
          </template>
          <a-table
            :dataSource="providerList"
            :columns="providerColumns"
            :pagination="false"
            :loading="loading"
            rowKey="id"
            size="middle"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'name'">
                <div class="provider-cell">
                  <strong>{{ record.name }}</strong>
                  <span class="mono-sub">{{ record.adapterType || record.providerType || 'openai-compatible' }}</span>
                </div>
              </template>
              <template v-else-if="column.key === 'models'">
                <span class="mono-text">{{ (record.models || []).length }} 个模型</span>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="record.enabled === false ? 'default' : 'success'">
                  {{ record.enabled === false ? '已停用' : '已启用' }}
                </a-tag>
              </template>
            </template>
          </a-table>
        </a-card>

        <a-card :bordered="false" class="section-card" style="margin-top: 16px" title="近期安全与管理审计动态">
          <template #extra>
            <a-button type="link" size="small" @click="goToMenu('policy')">查看完整日志 →</a-button>
          </template>
          <a-empty v-if="auditLogs.length === 0" description="暂无审计记录" :image="simpleImage" />
          <div v-else class="audit-list">
            <div v-for="log in auditLogs" :key="log.id" class="audit-item">
              <div class="audit-main">
                <span class="audit-action">{{ log.action || log.eventType || '系统操作' }}</span>
                <span class="audit-target">{{ log.targetType || '' }} {{ log.targetId || '' }}</span>
              </div>
              <span class="audit-time">{{ formatTime(log.createdAt) }}</span>
            </div>
          </div>
        </a-card>
      </a-col>

      <a-col :xs="24" :lg="9">
        <a-card :bordered="false" class="section-card" title="快捷治理入口">
          <div class="quick-grid">
            <button type="button" class="quick-item" @click="goToMenu('provider')">
              <span class="kpi-icon-box tone-emerald"><PhCpu :size="18" weight="duotone" /></span>
              <span class="quick-text">
                <strong>模型网关与目录</strong>
                <small>接入 DeepSeek / OpenAI 并发布模型</small>
              </span>
            </button>
            <button type="button" class="quick-item" @click="goToMenu('usage')">
              <span class="kpi-icon-box tone-indigo"><PhChartLineUp :size="18" weight="duotone" /></span>
              <span class="quick-text">
                <strong>额度策略与提额审批</strong>
                <small>配置组织默认限额与成员配额</small>
              </span>
            </button>
            <button type="button" class="quick-item" @click="goToMenu('policy')">
              <span class="kpi-icon-box tone-amber"><PhShieldCheck :size="18" weight="duotone" /></span>
              <span class="quick-text">
                <strong>桌面安全策略</strong>
                <small>控制云端模型锁、工具权限与审计</small>
              </span>
            </button>
            <button type="button" class="quick-item" @click="goToMenu('org')">
              <span class="kpi-icon-box tone-violet"><PhUsersThree :size="18" weight="duotone" /></span>
              <span class="quick-text">
                <strong>组织与成员管理</strong>
                <small>邀请成员、分配角色与重置密码</small>
              </span>
            </button>
          </div>
        </a-card>

        <a-card :bordered="false" class="section-card" style="margin-top: 16px" title="近 30 天模型用量分布">
          <a-empty v-if="modelBreakdown.length === 0" description="暂无模型调用数据" :image="simpleImage" />
          <div v-else class="usage-list">
            <div v-for="item in modelBreakdown" :key="item.model" class="usage-row-block">
              <div class="usage-meta">
                <span class="usage-model">{{ item.model }}</span>
                <span class="mono-text">{{ formatNumber(item.tokens) }} tokens</span>
              </div>
              <div class="usage-track">
                <div class="usage-fill" :style="{ width: `${item.percent}%` }" />
              </div>
            </div>
          </div>
        </a-card>
      </a-col>
    </a-row>
  </div>
</template>

<script setup lang="ts">
  import { computed, onMounted, reactive, ref } from 'vue';
  import { useRouter } from 'vue-router';
  import { Empty } from 'ant-design-vue';
  import dayjs from 'dayjs';
  import { PhBuildings, PhChartLineUp, PhCpu, PhShieldCheck, PhUsersThree } from '@phosphor-icons/vue';
  import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';
  import { useUserStore } from '/@/store/modules/system/user';

  const simpleImage = Empty.PRESENTED_IMAGE_SIMPLE;
  const router = useRouter();
  const userStore = useUserStore();

  const orgLoading = ref(false);
  const loading = ref(false);
  const orgList = ref<Array<Record<string, any>>>([]);
  const selectedOrgId = ref<string>('');

  const providerList = ref<Array<Record<string, any>>>([]);
  const memberCount = ref(0);
  const pendingResetCount = ref(0);
  const pendingApprovalCount = ref(0);
  const auditLogs = ref<Array<Record<string, any>>>([]);
  const usageSummary = reactive({
    totalTokens: 0,
    totalRequests: 0,
    byModel: [] as Array<Record<string, any>>,
  });

  const providerColumns = [
    { title: '提供商', key: 'name', dataIndex: 'name' },
    { title: 'API 地址', dataIndex: 'baseUrl', ellipsis: true },
    { title: '模型目录', key: 'models', width: 110 },
    { title: '状态', key: 'status', width: 96 },
  ];

  const currentOrgName = computed(() => {
    const found = orgList.value.find((o) => o.id === selectedOrgId.value);
    return found ? found.name : '未选择组织';
  });

  const enabledProviderCount = computed(() => providerList.value.filter((p) => p.enabled !== false).length);

  const publishedModelCount = computed(() =>
    providerList.value.reduce((sum, p) => sum + (Array.isArray(p.models) ? p.models.length : 0), 0)
  );

  const modelBreakdown = computed(() => {
    const rows = usageSummary.byModel || [];
    const total = rows.reduce((acc, item) => acc + Number(item.totalTokens || item.tokens || 0), 0) || 1;
    return rows.slice(0, 5).map((item) => {
      const tokens = Number(item.totalTokens || item.tokens || 0);
      return {
        model: item.model || item.modelId || 'unknown',
        tokens,
        percent: Math.max(4, Math.round((tokens / total) * 100)),
      };
    });
  });

  function formatNumber(val: number | undefined) {
    return Number(val || 0).toLocaleString('zh-CN');
  }

  function formatTime(ts?: string) {
    if (!ts) return '-';
    return dayjs(ts).format('MM-DD HH:mm');
  }

  /**
   * 递归扫描当前用户已授权菜单，按关键词安全跳转，避免硬编码路径导致 404
   */
  function findMenuPathByKeywords(nodes: any[], keywords: string[]): string | null {
    for (const node of nodes || []) {
      const text = `${node.menuName || ''} ${node.path || ''}`.toLowerCase();
      if (node.path && keywords.some((kw) => text.includes(kw))) {
        return node.path;
      }
      if (Array.isArray(node.children) && node.children.length > 0) {
        const hit = findMenuPathByKeywords(node.children, keywords);
        if (hit) return hit;
      }
    }
    return null;
  }

  function goToMenu(target: 'provider' | 'usage' | 'policy' | 'org') {
    const keywordMap: Record<typeof target, string[]> = {
      provider: ['provider', 'gateway', '模型'],
      usage: ['usage', 'quota', '用量', '额度'],
      policy: ['policy', '策略', '审计'],
      org: ['org', '组织'],
    };
    const path = findMenuPathByKeywords(userStore.getMenuTree || [], keywordMap[target]);
    if (path) {
      router.push(path);
    }
  }

  async function loadOrgs() {
    orgLoading.value = true;
    try {
      const res = await openworkAdminApi.listOrgs();
      const rows = Array.isArray(res?.data) ? res.data : [];
      orgList.value = rows;
      if (rows.length > 0 && !selectedOrgId.value) {
        selectedOrgId.value = rows[0].id;
      }
    } catch {
      orgList.value = [];
    } finally {
      orgLoading.value = false;
    }
  }

  async function loadOrgDashboard() {
    if (!selectedOrgId.value) return;
    loading.value = true;
    const orgId = selectedOrgId.value;
    try {
      const [provRes, memRes, usageRes, resetRes, approvalRes, auditRes] = await Promise.allSettled([
        openworkAdminApi.listProviders(orgId),
        openworkAdminApi.listMembers(orgId),
        openworkAdminApi.getOrgUsageSummary(orgId, 30),
        openworkAdminApi.listResetRequests(orgId, 'pending'),
        openworkAdminApi.listToolApprovals(orgId, 'pending'),
        openworkAdminApi.listAuditLogs(orgId, 6),
      ]);

      providerList.value = provRes.status === 'fulfilled' && Array.isArray(provRes.value?.data) ? provRes.value.data : [];
      memberCount.value = memRes.status === 'fulfilled' && Array.isArray(memRes.value?.data) ? memRes.value.data.length : 0;

      if (usageRes.status === 'fulfilled' && usageRes.value?.data) {
        const d = usageRes.value.data;
        usageSummary.totalTokens = Number(d.totalTokens ?? d.tokens ?? 0);
        usageSummary.totalRequests = Number(d.totalRequests ?? d.requestCount ?? 0);
        usageSummary.byModel = Array.isArray(d.byModel) ? d.byModel : Array.isArray(d.models) ? d.models : [];
      } else {
        usageSummary.totalTokens = 0;
        usageSummary.totalRequests = 0;
        usageSummary.byModel = [];
      }

      pendingResetCount.value =
        resetRes.status === 'fulfilled' && Array.isArray(resetRes.value?.data) ? resetRes.value.data.length : 0;
      pendingApprovalCount.value =
        approvalRes.status === 'fulfilled' && Array.isArray(approvalRes.value?.data) ? approvalRes.value.data.length : 0;
      auditLogs.value =
        auditRes.status === 'fulfilled' && Array.isArray(auditRes.value?.data) ? auditRes.value.data.slice(0, 6) : [];
    } finally {
      loading.value = false;
    }
  }

  onMounted(async () => {
    await loadOrgs();
    await loadOrgDashboard();
  });
</script>

<style lang="less" scoped>
  .haoz-dashboard {
    display: flex;
    flex-direction: column;
    gap: 18px;
  }

  .dash-header {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-end;
    justify-content: space-between;
    gap: 14px;
  }

  .dash-title {
    margin: 0;
    font-size: 20px;
    font-weight: 700;
    letter-spacing: -0.02em;
    color: var(--hw-text-primary);
  }

  .dash-subtitle {
    margin: 4px 0 0;
    font-size: 13px;
    color: var(--hw-text-muted);
  }

  .dash-actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
  }

  .kpi-card {
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 18px;
    box-shadow: var(--hw-card-shadow);
    height: 100%;
    transition: border-color 0.16s ease, transform 0.16s ease;

    &:hover {
      border-color: var(--hw-border-strong);
      transform: translateY(-1px);
    }
  }

  .kpi-top {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 12px;
  }

  .kpi-label {
    font-size: 12px;
    font-weight: 500;
    color: var(--hw-text-muted);
  }

  .kpi-icon-box {
    width: 34px;
    height: 34px;
    border-radius: 9px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;

    &.tone-indigo {
      background: linear-gradient(135deg, rgba(79, 70, 229, 0.14), rgba(99, 102, 241, 0.08));
      color: #4f46e5;
    }

    &.tone-emerald {
      background: linear-gradient(135deg, rgba(16, 185, 129, 0.15), rgba(5, 150, 105, 0.08));
      color: #059669;
    }

    &.tone-violet {
      background: linear-gradient(135deg, rgba(139, 92, 246, 0.15), rgba(124, 58, 237, 0.08));
      color: #7c3aed;
    }

    &.tone-amber {
      background: linear-gradient(135deg, rgba(245, 158, 11, 0.16), rgba(217, 119, 6, 0.08));
      color: #d97706;
    }
  }

  .kpi-value {
    font-size: 26px;
    font-weight: 700;
    letter-spacing: -0.03em;
    font-variant-numeric: tabular-nums;
    color: var(--hw-text-primary);
  }

  .kpi-foot {
    margin-top: 8px;
    font-size: 12px;
  }

  .kpi-muted {
    color: var(--hw-text-muted);
  }

  .pill {
    display: inline-block;
    font-size: 11px;
    font-weight: 600;
    padding: 2px 8px;
    border-radius: 99px;

    &.pill-ok {
      background: rgba(16, 185, 129, 0.14);
      color: #059669;
    }

    &.pill-info {
      background: var(--hw-accent-soft);
      color: var(--hw-accent-soft-text);
    }

    &.pill-warn {
      background: rgba(245, 158, 11, 0.16);
      color: #b45309;
    }
  }

  .provider-cell {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .mono-sub {
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-size: 11px;
    color: var(--hw-text-muted);
  }

  .mono-text {
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-size: 12px;
    color: var(--hw-text-secondary);
  }

  .quick-grid {
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .quick-item {
    display: flex;
    align-items: center;
    gap: 12px;
    width: 100%;
    padding: 11px 12px;
    border-radius: 10px;
    border: 1px solid var(--hw-border);
    background: var(--hw-bg-subtle);
    text-align: left;
    cursor: pointer;
    transition: all 0.15s ease;

    &:hover {
      border-color: var(--hw-border-strong);
      background: var(--hw-bg-hover);
      transform: translateX(2px);
    }
  }

  .quick-text {
    display: flex;
    flex-direction: column;
    gap: 2px;

    strong {
      font-size: 13px;
      font-weight: 600;
      color: var(--hw-text-primary);
    }

    small {
      font-size: 11px;
      color: var(--hw-text-muted);
    }
  }

  .usage-list {
    display: flex;
    flex-direction: column;
    gap: 14px;
  }

  .usage-meta {
    display: flex;
    justify-content: space-between;
    font-size: 12px;
    margin-bottom: 6px;
  }

  .usage-model {
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .usage-track {
    height: 7px;
    border-radius: 99px;
    background: var(--hw-bg-subtle);
    overflow: hidden;
  }

  .usage-fill {
    height: 100%;
    border-radius: 99px;
    background: var(--hw-accent);
    transition: width 0.25s ease;
  }

  .audit-list {
    display: flex;
    flex-direction: column;
  }

  .audit-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 10px 4px;
    border-bottom: 1px solid var(--hw-border);

    &:last-child {
      border-bottom: none;
    }
  }

  .audit-main {
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 0;
  }

  .audit-action {
    font-size: 13px;
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .audit-target {
    font-size: 11px;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    color: var(--hw-text-muted);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }

  .audit-time {
    font-size: 12px;
    color: var(--hw-text-muted);
    flex-shrink: 0;
  }
</style>
