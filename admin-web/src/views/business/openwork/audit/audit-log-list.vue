<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select
            v-model:value="selectedOrgId"
            style="width: 280px"
            placeholder="请选择组织"
            @change="loadLogs"
          >
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="拉取条数" class="smart-query-form-item">
          <a-select v-model:value="limit" style="width: 110px" @change="loadLogs">
            <a-select-option :value="50">最近 50 条</a-select-option>
            <a-select-option :value="100">最近 100 条</a-select-option>
            <a-select-option :value="200">最近 200 条</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="动作关键字" class="smart-query-form-item">
          <a-input v-model:value="keyword" style="width: 200px" allow-clear placeholder="筛选 action / target" />
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button @click="loadLogs">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="控制面操作审计日志（组织、成员、策略与受管资源变更留痕）">
      <a-table
        size="small"
        :loading="loading"
        :dataSource="filteredLogs"
        :columns="columns"
        rowKey="id"
        bordered
        :pagination="{ pageSize: 20 }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'action'">
            <a-tag color="blue">{{ record.action }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'summaryJson'">
            <span style="font-family: monospace; font-size: 12px">{{ record.summaryJson || '-' }}</span>
          </template>
        </template>
      </a-table>
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const limit = ref<number>(50);
const keyword = ref<string>('');
const loading = ref(false);
const logList = ref<any[]>([]);

const columns = [
  { title: '操作时间', dataIndex: 'createTime', width: 180 },
  { title: '操作人', dataIndex: 'actorId', width: 140 },
  { title: '动作', dataIndex: 'action', width: 180 },
  { title: '目标类型', dataIndex: 'targetType', width: 140 },
  { title: '目标ID', dataIndex: 'targetId', width: 200 },
  { title: '变更摘要', dataIndex: 'summaryJson', ellipsis: true },
];

const filteredLogs = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  if (!kw) return logList.value;
  return logList.value.filter(
    (item) =>
      String(item.action || '').toLowerCase().includes(kw) ||
      String(item.targetType || '').toLowerCase().includes(kw) ||
      String(item.targetId || '').toLowerCase().includes(kw) ||
      String(item.summaryJson || '').toLowerCase().includes(kw)
  );
});

async function loadOrgs() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0 && !selectedOrgId.value) {
    selectedOrgId.value = orgList.value[0].id;
    await loadLogs();
  }
}

async function loadLogs() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listAuditLogs(selectedOrgId.value, limit.value);
    logList.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

onMounted(loadOrgs);
</script>
