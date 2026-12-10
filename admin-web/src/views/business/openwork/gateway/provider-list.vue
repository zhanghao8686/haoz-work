<template>
  <div>
    <a-card size="small" :bordered="false" style="margin-bottom: 12px">
      <a-space>
        <span>当前管理组织：</span>
        <a-select v-model:value="selectedOrgId" style="width: 280px" @change="loadProviders">
          <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
            {{ org.name }} ({{ org.slug }})
          </a-select-option>
        </a-select>
        <a-button type="primary" :disabled="!selectedOrgId" @click="providerModalVisible = true">
          新增上游模型商
        </a-button>
      </a-space>
    </a-card>

    <a-card size="small" :bordered="false">
      <a-table
        size="small"
        :loading="loading"
        :data-source="providerList"
        :columns="providerColumns"
        row-key="id"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ text, record, column }">
          <template v-if="column.dataIndex === 'protocolFamily'">
            <a-tag color="blue">{{ text }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'hasApiKey'">
            <a-tag color="green">已加密托管 (v{{ record.keyVersion }})</a-tag>
          </template>
          <template v-if="column.dataIndex === 'modelCount'">
            <span>{{ record.models?.length || 0 }} 个模型</span>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button
                type="link"
                size="small"
                :loading="testingId === record.id"
                @click="onTestConnectivity(record)"
              >
                测试连通性
              </a-button>
              <a-button type="link" size="small" @click="openModelDrawer(record)">管理模型目录</a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新增上游模型商弹窗 -->
    <a-modal v-model:open="providerModalVisible" title="新增上游大模型提供商" @ok="submitCreateProvider">
      <a-form :model="providerForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="提供商名称" required>
          <a-input v-model:value="providerForm.name" placeholder="例如：公司 OpenAI 通道" />
        </a-form-item>
        <a-form-item label="协议类型" required>
          <a-select v-model:value="providerForm.protocolFamily">
            <a-select-option value="openai">OpenAI</a-select-option>
            <a-select-option value="openai_compat">OpenAI 兼容（DeepSeek/通义等）</a-select-option>
            <a-select-option value="anthropic">Anthropic (Claude)</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="上游 Base URL" required>
          <a-input v-model:value="providerForm.baseUrl" placeholder="例如：https://api.openai.com/v1" />
        </a-form-item>
        <a-form-item label="上游 API Key" required>
          <a-input-password v-model:value="providerForm.apiKey" placeholder="入库强制 AES-GCM 加密，绝不回显" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 模型目录管理抽屉 -->
    <a-drawer v-model:open="modelDrawerVisible" :title="`模型目录 - ${currentProvider?.name || ''}`" width="720">
      <div style="margin-bottom: 12px">
        <a-button type="primary" @click="modelModalVisible = true">添加 gwm_* 模型</a-button>
      </div>
      <a-table
        size="small"
        :data-source="currentProvider?.models || []"
        :columns="modelColumns"
        row-key="id"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ text, column }">
          <template v-if="column.dataIndex === 'isDefault'">
            <a-tag :color="text ? 'green' : 'default'">{{ text ? '默认模型' : '-' }}</a-tag>
          </template>
        </template>
      </a-table>
    </a-drawer>

    <!-- 添加模型弹窗 -->
    <a-modal v-model:open="modelModalVisible" title="添加组织可用模型（gwm_*）" @ok="submitAddModel">
      <a-form :model="modelForm" :label-col="{ span: 7 }" :wrapper-col="{ span: 16 }">
        <a-form-item label="网关别名 (gwm_*)" required>
          <a-input v-model:value="modelForm.gatewayModelId" placeholder="如 gwm_gpt4o" />
        </a-form-item>
        <a-form-item label="上游真实模型名" required>
          <a-input v-model:value="modelForm.upstreamModelName" placeholder="如 gpt-4o / deepseek-chat" />
        </a-form-item>
        <a-form-item label="前端展示名" required>
          <a-input v-model:value="modelForm.displayName" placeholder="如 GPT-4o 企业版" />
        </a-form-item>
        <a-form-item label="输入单价(/百万Token)">
          <a-input-number v-model:value="modelForm.inputPricePerMillion" :min="0" :step="0.5" style="width: 100%" />
        </a-form-item>
        <a-form-item label="输出单价(/百万Token)">
          <a-input-number v-model:value="modelForm.outputPricePerMillion" :min="0" :step="0.5" style="width: 100%" />
        </a-form-item>
        <a-form-item label="设为组织默认模型">
          <a-switch v-model:checked="modelForm.isDefault" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const loading = ref(false);
const providerList = ref<any[]>([]);
const testingId = ref('');

const providerColumns = [
  { title: '提供商名称', dataIndex: 'name' },
  { title: '协议', dataIndex: 'protocolFamily', width: 120 },
  { title: '上游地址', dataIndex: 'baseUrl' },
  { title: '密钥状态', dataIndex: 'hasApiKey', width: 150 },
  { title: '开放模型', dataIndex: 'modelCount', width: 100 },
  { title: '操作', dataIndex: 'action', width: 200 },
];

const modelColumns = [
  { title: '网关别名', dataIndex: 'gatewayModelId' },
  { title: '上游模型', dataIndex: 'upstreamModelName' },
  { title: '展示名', dataIndex: 'displayName' },
  { title: '输入单价', dataIndex: 'inputPricePerMillion', width: 95 },
  { title: '输出单价', dataIndex: 'outputPricePerMillion', width: 95 },
  { title: '默认', dataIndex: 'isDefault', width: 85 },
];

async function init() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0) {
    selectedOrgId.value = orgList.value[0].id;
    await loadProviders();
  }
}

async function loadProviders() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listProviders(selectedOrgId.value);
    providerList.value = res.data || [];
    if (currentProvider.value) {
      currentProvider.value = providerList.value.find((p) => p.id === currentProvider.value.id) || null;
    }
  } finally {
    loading.value = false;
  }
}

const providerModalVisible = ref(false);
const providerForm = reactive({ name: '', protocolFamily: 'openai_compat', baseUrl: '', apiKey: '' });

async function submitCreateProvider() {
  await openworkAdminApi.createProvider(selectedOrgId.value, { ...providerForm });
  message.success('上游模型商已加密保存');
  providerModalVisible.value = false;
  Object.assign(providerForm, { name: '', protocolFamily: 'openai_compat', baseUrl: '', apiKey: '' });
  await loadProviders();
}

async function onTestConnectivity(record: any) {
  testingId.value = record.id;
  try {
    const res = await openworkAdminApi.testProviderConnectivity(selectedOrgId.value, record.id);
    if (res.data?.reachable) {
      message.success(`${res.data.message}，耗时 ${res.data.latencyMs}ms`);
    } else {
      message.warning(`${res.data?.message || '连通失败'}（耗时 ${res.data?.latencyMs || 0}ms）`);
    }
  } finally {
    testingId.value = '';
  }
}

const modelDrawerVisible = ref(false);
const currentProvider = ref<any>(null);
const modelModalVisible = ref(false);
const modelForm = reactive({
  gatewayModelId: 'gwm_',
  upstreamModelName: '',
  displayName: '',
  inputPricePerMillion: 0,
  outputPricePerMillion: 0,
  isDefault: false,
});

function openModelDrawer(record: any) {
  currentProvider.value = record;
  modelDrawerVisible.value = true;
}

async function submitAddModel() {
  await openworkAdminApi.addModel(selectedOrgId.value, {
    providerId: currentProvider.value.id,
    ...modelForm,
  });
  message.success('模型已添加到组织目录');
  modelModalVisible.value = false;
  await loadProviders();
}

onMounted(init);
</script>
