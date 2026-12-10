<template>
  <div>
    <a-card size="small" :bordered="false" style="margin-bottom: 12px">
      <a-space>
        <span>当前管理组织：</span>
        <a-select
          v-model:value="selectedOrgId"
          style="width: 280px"
          placeholder="请选择企业组织"
          @change="loadPolicyData"
        >
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>
        <a-button @click="loadPolicyData">刷新</a-button>
      </a-space>
    </a-card>

    <a-row :gutter="16">
      <!-- 左侧：发布新版桌面安全策略 -->
      <a-col :span="10">
        <a-card size="small" title="发布新版桌面安全策略" :bordered="false">
          <a-form :model="policyForm" :label-col="{ span: 9 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="强制仅沙箱模式">
              <a-switch v-model:checked="policyForm.sandboxOnly" />
              <div style="font-size: 12px; color: #8c8c8c">开启后禁止员工在宿主机直接执行命令</div>
            </a-form-item>
            <a-form-item label="允许自填个人模型 Key">
              <a-switch v-model:checked="policyForm.allowLocalProviderKeys" />
              <div style="font-size: 12px; color: #8c8c8c">关闭后员工只能使用公司 AI 网关提供的模型</div>
            </a-form-item>
            <a-form-item label="客户端品牌名称">
              <a-input v-model:value="policyForm.brandAppName" placeholder="例如：Haoz Work" />
            </a-form-item>
            <a-form-item :wrapper-col="{ offset: 9, span: 14 }">
              <a-button type="primary" :loading="publishing" :disabled="!selectedOrgId" @click="publishPolicy">
                发布新版本策略
              </a-button>
            </a-form-item>
          </a-form>
        </a-card>
      </a-col>

      <!-- 右侧：策略版本历史 -->
      <a-col :span="14">
        <a-card size="small" title="策略版本历史（同组织仅最新一条生效）" :bordered="false">
          <a-table
            size="small"
            :loading="loading"
            :data-source="versions"
            :columns="versionColumns"
            row-key="id"
            bordered
            :pagination="false"
          >
            <template #bodyCell="{ text, column }">
              <template v-if="column.dataIndex === 'version'">
                <strong>v{{ text }}</strong>
              </template>
              <template v-if="column.dataIndex === 'active'">
                <a-tag :color="text ? 'green' : 'default'">{{ text ? '当前生效' : '历史版本' }}</a-tag>
              </template>
              <template v-if="column.dataIndex === 'sandboxOnly'">
                <a-tag :color="text ? 'blue' : 'default'">{{ text ? '强制沙箱' : '未限制' }}</a-tag>
              </template>
              <template v-if="column.dataIndex === 'allowLocalProviderKeys'">
                <a-tag :color="text ? 'orange' : 'green'">{{ text ? '允许自填' : '仅用网关' }}</a-tag>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const loading = ref(false);
const publishing = ref(false);
const versions = ref<any[]>([]);

const policyForm = reactive({
  sandboxOnly: true,
  allowLocalProviderKeys: false,
  brandAppName: 'Haoz Work',
});

const versionColumns = [
  { title: '版本', dataIndex: 'version', width: 70 },
  { title: '状态', dataIndex: 'active', width: 95 },
  { title: '沙箱策略', dataIndex: 'sandboxOnly', width: 100 },
  { title: '个人模型 Key', dataIndex: 'allowLocalProviderKeys', width: 105 },
  { title: '发布时间', dataIndex: 'publishedAt' },
];

async function init() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0) {
    selectedOrgId.value = orgList.value[0].id;
    await loadPolicyData();
  }
}

async function loadPolicyData() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listPolicyVersions(selectedOrgId.value);
    versions.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

async function publishPolicy() {
  if (!selectedOrgId.value) return;
  publishing.value = true;
  try {
    await openworkAdminApi.publishPolicy(selectedOrgId.value, {
      sandboxOnly: policyForm.sandboxOnly,
      allowLocalProviderKeys: policyForm.allowLocalProviderKeys,
      policy: policyForm.brandAppName ? { brandAppName: policyForm.brandAppName.trim() } : {},
    });
    message.success('新版本桌面安全策略已发布，客户端下次同步即生效');
    await loadPolicyData();
  } finally {
    publishing.value = false;
  }
}

onMounted(init);
</script>
