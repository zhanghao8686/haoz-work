<!--
  * 企业终端设备管理台账页（对齐原型：清晰实用、零无用 AI 装饰）
  * 支持：点击顶部状态卡快捷筛选、配置组织远程访问上限、右侧设备详情与事件抽屉、强制下线与恢复连接
-->
<template>
  <div class="device-page">
    <!-- 页头与组织选择 -->
    <div class="page-head">
      <div>
        <h1 class="page-title">设备管理</h1>
        <p class="page-desc">查看组织内成员已登录的桌面终端，管理在线状态、远程访问权限上限与异常设备下线</p>
      </div>
      <a-space>
        <a-select v-model:value="selectedOrgId" style="width: 240px" placeholder="选择组织" @change="loadAll">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>
        <a-button :loading="loading" @click="loadDevices">刷新</a-button>
      </a-space>
    </div>

    <!-- 4 张可点击状态快捷筛选卡片 -->
    <a-row :gutter="[12, 12]">
      <a-col :xs="12" :lg="6" v-for="card in statusCards" :key="card.key">
        <div
          class="stat-card"
          :class="{ selected: statusFilter === card.key }"
          @click="toggleStatusFilter(card.key)"
        >
          <div class="stat-top">
            <span class="stat-lbl">{{ card.label }}</span>
            <span v-if="card.dotClass" class="status-dot" :class="card.dotClass" />
          </div>
          <div class="stat-num">{{ card.count }}</div>
        </div>
      </a-col>
    </a-row>

    <!-- 组织远程访问最高允许级别策略条 -->
    <div class="policy-strip">
      <div class="policy-info">
        <div class="policy-title">组织远程访问最高允许级别</div>
        <div class="policy-desc">全公司员工在本机开启的权限不会超过此处上限；设为「不允许」时客户端超限选项自动置灰</div>
      </div>
      <a-space>
        <a-select v-model:value="orgMaxMode" style="width: 210px">
          <a-select-option value="off">不允许远程访问（最安全）</a-select-option>
          <a-select-option value="created">仅允许发起新任务</a-select-option>
          <a-select-option value="all">允许接管全部会话</a-select-option>
        </a-select>
        <a-button type="primary" :loading="savingPolicy" :disabled="!selectedOrgId" @click="saveOrgPolicy">
          保存策略
        </a-button>
      </a-space>
    </div>

    <!-- 设备台账卡片 -->
    <a-card :bordered="false" class="table-card">
      <div class="filter-bar">
        <a-space wrap>
          <a-input
            v-model:value="keyword"
            placeholder="搜索设备名称 / 成员邮箱 / 设备 ID"
            allow-clear
            style="width: 250px"
            @pressEnter="loadDevices"
          />
          <a-select v-model:value="selectedUserId" style="width: 210px" @change="loadDevices">
            <a-select-option value="ALL">全部成员</a-select-option>
            <a-select-option v-for="m in memberOptions" :key="m.id" :value="m.id">
              {{ m.label }}
            </a-select-option>
          </a-select>
          <a-button type="default" @click="loadDevices">查询</a-button>
          <a-button
            v-if="statusFilter !== 'all' || selectedUserId !== 'ALL' || keyword"
            type="link"
            size="small"
            @click="resetFilters"
          >
            清除筛选
          </a-button>
        </a-space>
        <span class="count-tip">共 {{ deviceList.length }} 台设备</span>
      </div>

      <a-table
        :data-source="deviceList"
        :columns="columns"
        :loading="loading"
        row-key="id"
        size="middle"
        :pagination="{ pageSize: 15, showSizeChanger: false }"
      >
        <template #bodyCell="{ record, column }">
          <template v-if="column.key === 'device'">
            <div class="dev-cell">
              <span class="os-badge">{{ formatOsShort(record.platform) }}</span>
              <div>
                <div class="dev-name">{{ record.label }}</div>
                <div class="dev-sub">
                  {{ formatPlatform(record.platform) }}
                  <span v-if="record.osVersion"> {{ record.osVersion }}</span>
                  <span v-if="record.arch"> · {{ record.arch }}</span>
                </div>
              </div>
            </div>
          </template>

          <template v-else-if="column.key === 'owner'">
            <div class="owner-cell">
              <span>{{ record.ownerName }}</span>
              <span class="dev-sub">{{ record.ownerEmail }}</span>
            </div>
          </template>

          <template v-else-if="column.key === 'status'">
            <a-tag v-if="record.status === 'online'" color="success">在线</a-tag>
            <a-tag v-else-if="record.status === 'disconnected'" color="error">已断开</a-tag>
            <a-tag v-else color="default">离线</a-tag>
          </template>

          <template v-else-if="column.key === 'access'">
            <div>{{ formatMode(record.effectiveRemoteAccessMode) }}</div>
            <div v-if="record.cappedByOrganization" class="cap-note">
              本机选「{{ formatMode(record.chosenRemoteAccessMode) }}」，受组织上限限制
            </div>
          </template>

          <template v-else-if="column.key === 'appVersion'">
            <span class="mono">{{ record.appVersion || '-' }}</span>
          </template>

          <template v-else-if="column.key === 'lastSeenAt'">
            <span class="mono">{{ formatTime(record.lastSeenAt) }}</span>
          </template>

          <template v-else-if="column.key === 'action'">
            <a-space :size="4">
              <a-button type="link" size="small" @click="openDetail(record)">详情</a-button>
              <a-button
                v-if="record.status !== 'disconnected'"
                type="link"
                danger
                size="small"
                @click="openDisconnectModal(record)"
              >
                强制下线
              </a-button>
              <a-button
                v-else
                type="link"
                size="small"
                @click="restoreDevice(record)"
              >
                恢复连接
              </a-button>
              <a-popconfirm
                title="确认从设备列表中移除该终端记录？"
                ok-text="确认移除"
                cancel-text="取消"
                @confirm="removeDevice(record)"
              >
                <a-button type="link" danger size="small">移除</a-button>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 右侧设备详情与最近 200 条活动事件抽屉 -->
    <a-drawer v-model:open="detailOpen" :title="detailDevice?.label || '设备详情'" :width="460">
      <a-spin :spinning="detailLoading">
        <template v-if="detailDevice">
          <a-descriptions :column="1" size="small" bordered>
            <a-descriptions-item label="设备 ID">
              <span class="mono">{{ detailDevice.id }}</span>
            </a-descriptions-item>
            <a-descriptions-item label="归属成员">
              {{ detailDevice.ownerName }} ({{ detailDevice.ownerEmail }})
            </a-descriptions-item>
            <a-descriptions-item label="系统与架构">
              {{ formatPlatform(detailDevice.platform) }} {{ detailDevice.osVersion || '' }} {{ detailDevice.arch || '' }}
            </a-descriptions-item>
            <a-descriptions-item label="客户端版本">
              <span class="mono">{{ detailDevice.appVersion || '-' }}</span>
            </a-descriptions-item>
            <a-descriptions-item label="生效远程权限">
              {{ formatMode(detailDevice.effectiveRemoteAccessMode) }}
            </a-descriptions-item>
            <a-descriptions-item label="中继通道状态">
              <a-space :size="8" align="center">
                <a-tag :color="detailDevice.relayConnected ? 'success' : 'default'">
                  {{ detailDevice.relayConnected ? '已建立 WebSocket 长连接' : '未建连' }}
                </a-tag>
                <a-button
                  size="small"
                  :loading="pinging"
                  :disabled="detailDevice.status === 'disconnected'"
                  @click="runPingProbe"
                >
                  连通性探测 (Ping)
                </a-button>
              </a-space>
            </a-descriptions-item>
            <a-descriptions-item label="最近心跳时间">
              {{ formatTime(detailDevice.lastSeenAt) }}
            </a-descriptions-item>
            <a-descriptions-item v-if="detailDevice.statusDetail" label="状态说明">
              {{ detailDevice.statusDetail }}
            </a-descriptions-item>
          </a-descriptions>

          <a-alert
            v-if="pingResult"
            style="margin-top: 12px"
            :type="pingResult.reachable ? 'success' : 'warning'"
            show-icon
            :message="pingResult.message"
            :description="pingResult.detail || undefined"
          />

          <div class="events-title">最近活动记录（最多保留 200 条）</div>
          <a-empty v-if="!detailEvents.length" description="暂无活动记录" />
          <a-timeline v-else>
            <a-timeline-item
              v-for="evt in detailEvents"
              :key="evt.id"
              :color="evt.level === 'warning' ? 'red' : 'blue'"
            >
              <div class="evt-msg">{{ evt.message }}</div>
              <div class="evt-time">{{ formatTime(evt.createdAt) }}</div>
            </a-timeline-item>
          </a-timeline>
        </template>
      </a-spin>
    </a-drawer>

    <!-- 强制下线二次确认弹窗 -->
    <a-modal
      v-model:open="disconnectModalOpen"
      title="确认强制下线该设备？"
      ok-text="确认强制下线"
      ok-type="danger"
      cancel-text="取消"
      :confirm-loading="disconnecting"
      @ok="confirmDisconnect"
    >
      <p style="margin-bottom: 12px">
        强制下线「<strong>{{ disconnectTarget?.label }}</strong>」（{{ disconnectTarget?.ownerEmail }}）后，
        该设备将被立即阻断心跳上报并要求重新授权，操作会记入安全审计日志。
      </p>
      <a-input
        v-model:value="disconnectReason"
        placeholder="填写断开原因（可选，如：设备丢失 / 异常登录）"
        :maxlength="200"
      />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
  import { computed, onMounted, reactive, ref } from 'vue';
  import { message } from 'ant-design-vue';
  import dayjs from 'dayjs';
  import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

  const loading = ref(false);
  const savingPolicy = ref(false);
  const orgList = ref<any[]>([]);
  const memberList = ref<any[]>([]);
  const selectedOrgId = ref('');
  const selectedUserId = ref('ALL');
  const statusFilter = ref<'all' | 'online' | 'offline' | 'disconnected'>('all');
  const keyword = ref('');
  const orgMaxMode = ref('off');

  const summary = reactive({ total: 0, online: 0, offline: 0, disconnected: 0 });
  const deviceList = ref<any[]>([]);

  const statusCards = computed(() => [
    { key: 'all' as const, label: '全部设备', count: summary.total, dotClass: '' },
    { key: 'online' as const, label: '当前在线', count: summary.online, dotClass: 'dot-green' },
    { key: 'offline' as const, label: '离线设备', count: summary.offline, dotClass: 'dot-gray' },
    { key: 'disconnected' as const, label: '已断开 / 强退', count: summary.disconnected, dotClass: 'dot-red' },
  ]);

  const memberOptions = computed(() =>
    memberList.value.map((m) => ({
      id: m.userId || m.id,
      label: m.email || m.name || m.userId || m.id,
    }))
  );

  const columns = [
    { title: '设备名称与平台', key: 'device' },
    { title: '归属成员', key: 'owner', width: 200 },
    { title: '状态', key: 'status', width: 96 },
    { title: '远程访问权限', key: 'access', width: 200 },
    { title: '客户端版本', key: 'appVersion', width: 120 },
    { title: '最近活跃', key: 'lastSeenAt', width: 160 },
    { title: '操作', key: 'action', width: 190 },
  ];

  function formatOsShort(platform?: string) {
    if (platform === 'darwin') return 'Mac';
    if (platform === 'win32') return 'Win';
    if (platform === 'linux') return 'Lin';
    return 'PC';
  }

  function formatPlatform(platform?: string) {
    if (platform === 'darwin') return 'macOS';
    if (platform === 'win32') return 'Windows';
    if (platform === 'linux') return 'Linux';
    return platform || 'Desktop';
  }

  function formatMode(mode?: string) {
    if (mode === 'all') return '允许接管全部会话';
    if (mode === 'created') return '仅允许发起新任务';
    return '不允许远程访问';
  }

  function formatTime(iso?: string) {
    if (!iso) return '-';
    return dayjs(iso).format('YYYY-MM-DD HH:mm:ss');
  }

  function toggleStatusFilter(key: 'all' | 'online' | 'offline' | 'disconnected') {
    statusFilter.value = statusFilter.value === key ? 'all' : key;
    loadDevices();
  }

  function resetFilters() {
    statusFilter.value = 'all';
    selectedUserId.value = 'ALL';
    keyword.value = '';
    loadDevices();
  }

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
    const [memRes] = await Promise.allSettled([openworkAdminApi.listMembers(selectedOrgId.value)]);
    memberList.value = memRes.status === 'fulfilled' ? memRes.value?.data || [] : [];
    await loadDevices();
  }

  async function loadDevices() {
    if (!selectedOrgId.value) return;
    loading.value = true;
    try {
      const params: Record<string, string> = {};
      if (keyword.value.trim()) params.keyword = keyword.value.trim();
      if (statusFilter.value !== 'all') params.status = statusFilter.value;
      if (selectedUserId.value !== 'ALL') params.userId = selectedUserId.value;

      const res = await openworkAdminApi.listOrgDevices(selectedOrgId.value, params);
      const data = res.data || {};
      summary.total = Number(data.summary?.total || 0);
      summary.online = Number(data.summary?.online || 0);
      summary.offline = Number(data.summary?.offline || 0);
      summary.disconnected = Number(data.summary?.disconnected || 0);
      orgMaxMode.value = data.maxRemoteAccessMode || 'off';
      deviceList.value = Array.isArray(data.devices) ? data.devices : [];
    } finally {
      loading.value = false;
    }
  }

  async function saveOrgPolicy() {
    savingPolicy.value = true;
    try {
      await openworkAdminApi.saveOrgDevicePolicy(selectedOrgId.value, orgMaxMode.value);
      message.success('组织远程访问最高权限策略已保存');
      await loadDevices();
    } finally {
      savingPolicy.value = false;
    }
  }

  // 右侧详情抽屉
  const detailOpen = ref(false);
  const detailLoading = ref(false);
  const detailDevice = ref<any>(null);
  const detailEvents = ref<any[]>([]);
  const pinging = ref(false);
  const pingResult = ref<any>(null);

  async function openDetail(record: any) {
    detailOpen.value = true;
    detailLoading.value = true;
    detailDevice.value = record;
    detailEvents.value = [];
    pingResult.value = null;
    try {
      const res = await openworkAdminApi.getOrgDeviceDetail(selectedOrgId.value, record.id);
      detailDevice.value = res.data?.device || record;
      detailEvents.value = res.data?.events || [];
    } finally {
      detailLoading.value = false;
    }
  }

  async function runPingProbe() {
    if (!detailDevice.value?.id || !selectedOrgId.value) return;
    pinging.value = true;
    pingResult.value = null;
    try {
      const res = await openworkAdminApi.pingOrgDevice(selectedOrgId.value, detailDevice.value.id);
      pingResult.value = res.data || null;
      if (res.data && typeof res.data.relayConnected === 'boolean') {
        detailDevice.value = { ...detailDevice.value, relayConnected: res.data.relayConnected };
      }
    } finally {
      pinging.value = false;
    }
  }

  // 强制下线弹窗
  const disconnectModalOpen = ref(false);
  const disconnecting = ref(false);
  const disconnectTarget = ref<any>(null);
  const disconnectReason = ref('');

  function openDisconnectModal(record: any) {
    disconnectTarget.value = record;
    disconnectReason.value = '';
    disconnectModalOpen.value = true;
  }

  async function confirmDisconnect() {
    if (!disconnectTarget.value) return;
    disconnecting.value = true;
    try {
      await openworkAdminApi.disconnectOrgDevice(selectedOrgId.value, disconnectTarget.value.id, disconnectReason.value);
      message.success(`已强制下线「${disconnectTarget.value.label}」`);
      disconnectModalOpen.value = false;
      await loadDevices();
    } finally {
      disconnecting.value = false;
    }
  }

  async function restoreDevice(record: any) {
    await openworkAdminApi.restoreOrgDevice(selectedOrgId.value, record.id);
    message.success(`已恢复「${record.label}」的连接许可`);
    await loadDevices();
  }

  async function removeDevice(record: any) {
    await openworkAdminApi.removeOrgDevice(selectedOrgId.value, record.id);
    message.success(`已移除「${record.label}」`);
    await loadDevices();
  }

  onMounted(init);
</script>

<style lang="less" scoped>
  .device-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
  }

  .page-head {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-end;
    justify-content: space-between;
    gap: 12px;
  }

  .page-title {
    margin: 0;
    font-size: 20px;
    font-weight: 700;
    letter-spacing: -0.02em;
    color: var(--hw-text-primary);
  }

  .page-desc {
    margin: 4px 0 0;
    font-size: 12.5px;
    color: var(--hw-text-muted);
  }

  .stat-card {
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 14px 16px;
    cursor: pointer;
    transition: all 0.14s ease;

    &:hover {
      border-color: var(--hw-border-strong);
    }

    &.selected {
      border-color: var(--hw-accent);
      box-shadow: 0 0 0 1px var(--hw-accent);
    }
  }

  .stat-top {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  .stat-lbl {
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .stat-num {
    margin-top: 6px;
    font-size: 24px;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
    color: var(--hw-text-primary);
  }

  .status-dot {
    width: 7px;
    height: 7px;
    border-radius: 50%;

    &.dot-green {
      background: #059669;
    }

    &.dot-gray {
      background: #a1a1aa;
    }

    &.dot-red {
      background: #dc2626;
    }
  }

  .policy-strip {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    background: var(--hw-bg-card);
    border: 1px solid var(--hw-border);
    border-radius: var(--hw-card-radius);
    padding: 14px 18px;
  }

  .policy-title {
    font-size: 13.5px;
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .policy-desc {
    font-size: 12px;
    color: var(--hw-text-muted);
    margin-top: 2px;
  }

  .filter-bar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    margin-bottom: 14px;
  }

  .count-tip {
    font-size: 12px;
    color: var(--hw-text-muted);
  }

  .dev-cell {
    display: flex;
    align-items: center;
    gap: 10px;
  }

  .os-badge {
    width: 34px;
    height: 34px;
    border-radius: 8px;
    background: var(--hw-bg-subtle);
    color: var(--hw-text-secondary);
    font-size: 11px;
    font-weight: 700;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex-shrink: 0;
  }

  .dev-name {
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .dev-sub {
    font-size: 11.5px;
    color: var(--hw-text-muted);
  }

  .owner-cell {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  .cap-note {
    font-size: 11px;
    color: #d97706;
    margin-top: 2px;
  }

  .mono {
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-size: 12px;
  }

  .events-title {
    margin: 20px 0 14px;
    font-size: 13.5px;
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .evt-msg {
    font-size: 13px;
    color: var(--hw-text-primary);
  }

  .evt-time {
    font-size: 11.5px;
    color: var(--hw-text-muted);
    margin-top: 2px;
  }
</style>
