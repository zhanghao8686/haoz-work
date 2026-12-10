<template>
  <div>
    <a-card size="small" :bordered="false" style="margin-bottom: 12px">
      <a-space>
        <span>当前管理组织：</span>
        <a-select v-model:value="selectedOrgId" style="width: 280px" @change="loadAll">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>
        <a-select v-model:value="days" style="width: 120px" @change="loadAll">
          <a-select-option :value="7">近 7 天</a-select-option>
          <a-select-option :value="30">近 30 天</a-select-option>
        </a-select>
        <a-button @click="loadAll">刷新</a-button>
      </a-space>
    </a-card>

    <!-- 汇总指标卡 -->
    <a-row :gutter="12" style="margin-bottom: 12px">
      <a-col :span="6">
        <a-card size="small" :bordered="false">
          <a-statistic title="周期总请求数" :value="summary.totalRequests || 0" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" :bordered="false">
          <a-statistic title="周期总 Token 消耗" :value="summary.totalTokens || 0" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" :bordered="false">
          <a-statistic title="周期估算费用 ($)" :value="summary.totalEstimatedCost || 0" :precision="4" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" :bordered="false">
          <a-statistic title="待审批提额单" :value="pendingCount" />
        </a-card>
      </a-col>
    </a-row>

    <a-card size="small" :bordered="false">
      <a-tabs v-model:active-key="activeTab">
        <a-tab-pane key="requests" tab="员工提额/重置审批">
          <a-table
            size="small"
            :data-source="resetRequests"
            :columns="resetColumns"
            row-key="id"
            bordered
            :pagination="false"
          >
            <template #bodyCell="{ text, record, column }">
              <template v-if="column.dataIndex === 'status'">
                <a-tag :color="text === 'pending' ? 'orange' : text === 'approved' ? 'green' : 'red'">
                  {{ text === 'pending' ? '待审批' : text === 'approved' ? '已通过' : '已驳回' }}
                </a-tag>
              </template>
              <template v-if="column.dataIndex === 'action'">
                <div class="smart-table-operate" v-if="record.status === 'pending'">
                  <a-button type="link" size="small" @click="openReviewModal(record, true)">通过并清零</a-button>
                  <a-button type="link" danger size="small" @click="openReviewModal(record, false)">驳回</a-button>
                </div>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="quota" tab="组织默认额度配置">
          <a-form :model="quotaForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 10 }">
            <a-form-item label="每日 Token 上限">
              <a-input-number v-model:value="quotaForm.dailyTokenLimit" :min="0" style="width: 100%" placeholder="留空表示不限制" />
            </a-form-item>
            <a-form-item label="每月 Token 上限">
              <a-input-number v-model:value="quotaForm.monthlyTokenLimit" :min="0" style="width: 100%" placeholder="留空表示不限制" />
            </a-form-item>
            <a-form-item label="每分钟请求数 (RPM)">
              <a-input-number v-model:value="quotaForm.rpmLimit" :min="1" :max="10000" style="width: 100%" />
            </a-form-item>
            <a-form-item :wrapper-col="{ offset: 6, span: 10 }">
              <a-button type="primary" :disabled="!selectedOrgId" @click="saveOrgQuota">保存组织默认额度</a-button>
            </a-form-item>
          </a-form>
        </a-tab-pane>

        <a-tab-pane key="records" tab="近期调用明细">
          <a-table
            size="small"
            :data-source="summary.records || []"
            :columns="recordColumns"
            row-key="requestId"
            bordered
            :pagination="{ pageSize: 15 }"
          />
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
import { computed, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const days = ref(7);
const activeTab = ref('requests');
const summary = ref<any>({});
const resetRequests = ref<any[]>([]);

const pendingCount = computed(() => resetRequests.value.filter((r) => r.status === 'pending').length);

const resetColumns = [
  { title: '申请 ID', dataIndex: 'id', width: 200 },
  { title: '申请成员 ID', dataIndex: 'userId', width: 200 },
  { title: '申请原因', dataIndex: 'reason' },
  { title: '状态', dataIndex: 'status', width: 90 },
  { title: '提交时间', dataIndex: 'createTime', width: 170 },
  { title: '操作', dataIndex: 'action', width: 160 },
];

const recordColumns = [
  { title: '请求 ID', dataIndex: 'requestId', width: 190 },
  { title: '网关模型', dataIndex: 'gatewayModelId', width: 140 },
  { title: '状态码', dataIndex: 'httpStatus', width: 80 },
  { title: '输入 Token', dataIndex: 'promptTokens', width: 100 },
  { title: '输出 Token', dataIndex: 'completionTokens', width: 100 },
  { title: '估算费用', dataIndex: 'estimatedCost', width: 100 },
  { title: '总耗时(ms)', dataIndex: 'latencyMs', width: 100 },
  { title: '调用时间', dataIndex: 'createTime', width: 170 },
];

const quotaForm = reactive<{ dailyTokenLimit?: number; monthlyTokenLimit?: number; rpmLimit: number }>({
  dailyTokenLimit: 100000,
  monthlyTokenLimit: 3000000,
  rpmLimit: 60,
});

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
  const [sumRes, reqRes] = await Promise.all([
    openworkAdminApi.getOrgUsageSummary(selectedOrgId.value, days.value),
    openworkAdminApi.listResetRequests(selectedOrgId.value),
  ]);
  summary.value = sumRes.data || {};
  resetRequests.value = reqRes.data || [];
}

async function saveOrgQuota() {
  await openworkAdminApi.saveOrgDefaultQuota(selectedOrgId.value, { ...quotaForm });
  message.success('组织默认额度策略已保存');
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

onMounted(init);
</script>
