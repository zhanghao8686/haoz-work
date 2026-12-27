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
            <a-select-option value="approved">已批准一次</a-select-option>
            <a-select-option value="rejected">已驳回</a-select-option>
            <a-select-option value="expired">已过期</a-select-option>
            <a-select-option value="used">已核销</a-select-option>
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
            <a-tag :color="record.status === 'pending' ? 'orange' : record.status === 'approved' ? 'green' : record.status === 'rejected' ? 'red' : 'default'">
              {{ statusLabel(record.status) }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div v-if="record.status === 'pending'" class="smart-table-operate">
              <a-button type="link" size="small" :disabled="deciding" @click="handleDecide(record.id, 'approved')">批准一次</a-button>
              <a-button type="link" danger size="small" :disabled="deciding" @click="handleDecide(record.id, 'rejected')">驳回</a-button>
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

const orgList = ref<{ id: string; name: string; slug: string }[]>([]);
const deciding = ref(false);
let requestSequence = 0;
const selectedOrgId = ref('');
const statusFilter = ref<string | undefined>(undefined);
const loading = ref(false);
const list = ref<{ id: string; status: string; reviewNote?: string }[]>([]);

const columns = [
  { title: '发起时间', dataIndex: 'createTime', width: 170 },
  { title: '申请人ID', dataIndex: 'requesterUserId', width: 180 },
  { title: '工具名称', dataIndex: 'toolName', width: 160 },
  { title: '申请说明', dataIndex: 'reason', ellipsis: true },
  { title: '状态', dataIndex: 'status', width: 100 },
  { title: '操作', dataIndex: 'action', width: 170 },
];

/** 展示服务端状态，明确批准只能使用一次。 */
function statusLabel(st: string) {
  const m: Record<string, string> = { pending: '待审批', approved: '已批准一次', used: '已核销', rejected: '已驳回', expired: '已过期' };
  return m[st] || st;
}

/** 加载可管理的组织及默认队列。 */
async function init() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0) {
    selectedOrgId.value = orgList.value[0].id;
    await loadList();
  }
}

/** 切换组织或筛选条件后忽略旧请求，避免误操作。 */
async function loadList() {
  const requestId = ++requestSequence;
  list.value = [];
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listToolApprovals(selectedOrgId.value, statusFilter.value);
    if (requestId === requestSequence) list.value = res.data || [];
  } finally {
    if (requestId === requestSequence) loading.value = false;
  }
}

/** 防止重复提交，并在冲突或过期后刷新真实状态。 */
async function handleDecide(id: string, decision: 'approved' | 'rejected') {
  if (deciding.value || !selectedOrgId.value) return;
  deciding.value = true;
  try {
    await openworkAdminApi.decideToolApproval(selectedOrgId.value, id, {
      decision,
      note: decision === 'approved' ? '管理员批准一次' : '管理员驳回',
    });
    message.success(decision === 'approved' ? '已批准一次' : '已驳回申请');
  } finally {
    deciding.value = false;
    await loadList();
  }
}

onMounted(init);
</script>
