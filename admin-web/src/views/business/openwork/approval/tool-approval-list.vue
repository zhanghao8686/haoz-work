<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select v-model:value="selectedOrgId" style="width: 280px" @change="loadList">
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="审批状态" class="smart-query-form-item">
          <a-select v-model:value="statusFilter" style="width: 130px" allow-clear placeholder="全部状态" @change="loadList">
            <a-select-option value="pending">待审批</a-select-option>
            <a-select-option value="approved">已通过</a-select-option>
            <a-select-option value="rejected">已驳回</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button @click="loadList">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="高危工具调用审批队列（员工发起高危操作后在此实时审批并留痕审计）">
      <a-table size="small" :loading="loading" :dataSource="list" :columns="columns" rowKey="id" bordered>
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'status'">
            <a-tag :color="record.status === 'pending' ? 'orange' : record.status === 'approved' ? 'green' : 'red'">
              {{ statusLabel(record.status) }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div v-if="record.status === 'pending'" class="smart-table-operate">
              <a-button type="link" size="small" @click="handleDecide(record, 'approved')">同意放行</a-button>
              <a-button type="link" danger size="small" @click="handleDecide(record, 'rejected')">驳回</a-button>
            </div>
            <span v-else>{{ record.reviewNote || '已处理' }}</span>
          </template>
        </template>
      </a-table>
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { message } from 'ant-design-vue';
import { ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const statusFilter = ref<string | undefined>(undefined);
const loading = ref(false);
const list = ref<any[]>([]);

const columns = [
  { title: '发起时间', dataIndex: 'createTime', width: 170 },
  { title: '申请人ID', dataIndex: 'requesterUserId', width: 180 },
  { title: '工具名称', dataIndex: 'toolName', width: 160 },
  { title: '申请说明', dataIndex: 'reason', ellipsis: true },
  { title: '状态', dataIndex: 'status', width: 100 },
  { title: '操作', dataIndex: 'action', width: 170 },
];

function statusLabel(st: string) {
  const m: Record<string, string> = { pending: '待审批', approved: '已通过', rejected: '已驳回', expired: '已过期' };
  return m[st] || st;
}

async function init() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0) {
    selectedOrgId.value = orgList.value[0].id;
    await loadList();
  }
}

async function loadList() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listToolApprovals(selectedOrgId.value, statusFilter.value);
    list.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

async function handleDecide(record: any, decision: string) {
  await openworkAdminApi.decideToolApproval(selectedOrgId.value, record.id, {
    decision,
    note: decision === 'approved' ? '管理员确认放行' : '管理员驳回',
  });
  message.success(decision === 'approved' ? '已同意放行' : '已驳回申请');
  await loadList();
}

onMounted(init);
</script>
