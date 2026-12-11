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
        <a-popconfirm
          title="确认将全库旧版密文重加密为当前最新主密钥版本？"
          ok-text="立即轮换"
          cancel-text="取消"
          @confirm="onRotateMasterKey"
        >
          <a-button :loading="rotating">在线轮换主密钥</a-button>
        </a-popconfirm>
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
          <template v-if="column.dataIndex === 'authMode'">
            <a-tag :color="record.authMode === 'member_oauth' ? 'purple' : 'green'">
              {{ record.authMode === 'member_oauth' ? '成员个人 OAuth' : `组织密钥 (v${record.keyVersion})` }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'modelCount'">
            <span>{{ record.models?.length || 0 }} 个模型</span>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button
                v-if="record.authMode !== 'member_oauth'"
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
            <a-select-option value="openai">OpenAI (Chat / Responses)</a-select-option>
            <a-select-option value="openai_compat">OpenAI 兼容（DeepSeek/通义等）</a-select-option>
            <a-select-option value="anthropic">Anthropic (Claude)</a-select-option>
            <a-select-option value="gemini">Google Gemini 原生协议</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="鉴权模式" required>
          <a-select v-model:value="providerForm.authMode">
            <a-select-option value="org_api_key">组织统一托管 API Key</a-select-option>
            <a-select-option value="member_oauth">成员个人 OAuth 凭据</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="上游 Base URL" required>
          <a-input v-model:value="providerForm.baseUrl" placeholder="例如：https://api.openai.com/v1" />
        </a-form-item>
        <a-form-item v-if="providerForm.authMode !== 'member_oauth'" label="上游 API Key" required>
          <a-input-password v-model:value="providerForm.apiKey" placeholder="入库强制 AES-GCM 加密，绝不回显" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 模型目录管理抽屉 -->
    <a-drawer v-model:open="modelDrawerVisible" :title="`模型目录 - ${currentProvider?.name || ''}`" width="840">
      <div style="margin-bottom: 12px">
        <a-space>
          <a-button
            v-if="currentProvider?.authMode !== 'member_oauth'"
            type="primary"
            :loading="discovering"
            @click="onDiscoverModels"
          >
            从上游拉取模型
          </a-button>
          <a-button @click="modelModalVisible = true">手动添加 gwm_* 模型</a-button>
        </a-space>
      </div>
      <a-table
        size="small"
        :data-source="currentProvider?.models || []"
        :columns="modelColumns"
        row-key="id"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ text, record, column }">
          <template v-if="column.dataIndex === 'isDefault'">
            <a-tag :color="text ? 'green' : 'default'">{{ text ? '默认模型' : '-' }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <a-space>
              <a-button type="link" size="small" @click="openAccessModal(record)">权限规则</a-button>
              <a-button type="link" size="small" @click="openRouteModal(record)">降级路由</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-drawer>

    <!-- 从上游拉取模型批量导入弹窗 -->
    <a-modal
      v-model:open="discoverModalVisible"
      :title="`从上游拉取模型 - ${currentProvider?.name || ''}`"
      width="820px"
      :confirm-loading="batchImporting"
      ok-text="导入选中模型"
      @ok="submitBatchImport"
    >
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px">
        <a-input-search
          v-model:value="discoverKeyword"
          placeholder="搜索上游模型名..."
          style="width: 280px"
          allow-clear
        />
        <span style="color: #888">共拉取 {{ discoveredModels.length }} 个模型，已勾选 {{ selectedModelKeys.length }} 个</span>
      </div>
      <a-table
        size="small"
        :data-source="filteredDiscoveredModels"
        :columns="discoverColumns"
        row-key="upstreamModelName"
        :row-selection="{
          selectedRowKeys: selectedModelKeys,
          onChange: (keys: any[]) => (selectedModelKeys = keys),
          getCheckboxProps: (record: any) => ({ disabled: record.alreadyAdded }),
        }"
        :pagination="{ pageSize: 10 }"
        bordered
      >
        <template #bodyCell="{ record, column }">
          <template v-if="column.dataIndex === 'suggestedGatewayModelId'">
            <a-input v-model:value="record.suggestedGatewayModelId" size="small" :disabled="record.alreadyAdded" />
          </template>
          <template v-if="column.dataIndex === 'displayName'">
            <a-input v-model:value="record.displayName" size="small" :disabled="record.alreadyAdded" />
          </template>
          <template v-if="column.dataIndex === 'alreadyAdded'">
            <a-tag :color="record.alreadyAdded ? 'green' : 'default'">
              {{ record.alreadyAdded ? '已导入' : '待导入' }}
            </a-tag>
          </template>
        </template>
      </a-table>
    </a-modal>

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

    <!-- 模型细粒度权限弹窗 -->
    <a-modal
      v-model:open="accessModalVisible"
      :title="`模型访问权限 - ${currentModel?.gatewayModelId || ''}`"
      width="680px"
      @ok="submitAccessRules"
    >
      <p style="color: #888; margin-bottom: 10px">
        规则列表为空时默认向全组织开放；配置规则后按「指定成员 &gt; 角色 &gt; 全组织」优先级判定。
      </p>
      <div v-for="(rule, idx) in accessRules" :key="idx" style="display: flex; gap: 8px; margin-bottom: 8px">
        <a-select v-model:value="rule.subjectType" style="width: 130px">
          <a-select-option value="org_all">全组织</a-select-option>
          <a-select-option value="role">按角色</a-select-option>
          <a-select-option value="user">按成员 ID</a-select-option>
        </a-select>
        <a-input
          v-model:value="rule.subjectId"
          :disabled="rule.subjectType === 'org_all'"
          placeholder="角色名(admin/member) 或用户 ID"
          style="flex: 1"
        />
        <a-select v-model:value="rule.allowFlag" style="width: 100px">
          <a-select-option :value="true">允许</a-select-option>
          <a-select-option :value="false">拒绝</a-select-option>
        </a-select>
        <a-button danger size="small" @click="accessRules.splice(idx, 1)">删除</a-button>
      </div>
      <a-button type="dashed" block @click="accessRules.push({ subjectType: 'role', subjectId: 'member', allowFlag: true })">
        + 添加一条权限规则
      </a-button>
    </a-modal>

    <!-- 多上游主备降级路由弹窗 -->
    <a-modal
      v-model:open="routeModalVisible"
      :title="`多上游主备 Fallback 路由 - ${currentModel?.gatewayModelId || ''}`"
      width="760px"
      @ok="submitModelRoutes"
    >
      <p style="color: #888; margin-bottom: 10px">
        主上游在首字节前返回连接失败、超时或 5xx/429 时，网关将按优先级升序自动切换至以下备用上游。
      </p>
      <div v-for="(route, idx) in modelRoutes" :key="idx" style="display: flex; gap: 8px; margin-bottom: 8px">
        <a-select v-model:value="route.providerId" placeholder="选择备用提供商" style="width: 200px">
          <a-select-option v-for="p in providerList" :key="p.id" :value="p.id">{{ p.name }}</a-select-option>
        </a-select>
        <a-input v-model:value="route.upstreamModelId" placeholder="备用上游真实模型名" style="flex: 1" />
        <a-input-number v-model:value="route.priority" :min="1" placeholder="优先级" style="width: 85px" />
        <a-input-number v-model:value="route.timeoutMs" :min="1000" :step="1000" placeholder="超时ms" style="width: 105px" />
        <a-switch v-model:checked="route.enabled" />
        <a-button danger size="small" @click="modelRoutes.splice(idx, 1)">删除</a-button>
      </div>
      <a-button
        type="dashed"
        block
        @click="modelRoutes.push({ providerId: providerList[0]?.id || '', upstreamModelId: '', priority: 20, timeoutMs: 30000, enabled: true })"
      >
        + 添加一条备用路由
      </a-button>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const loading = ref(false);
const rotating = ref(false);
const providerList = ref<any[]>([]);
const testingId = ref('');

const providerColumns = [
  { title: '提供商名称', dataIndex: 'name' },
  { title: '协议', dataIndex: 'protocolFamily', width: 120 },
  { title: '上游地址', dataIndex: 'baseUrl' },
  { title: '鉴权与密钥状态', dataIndex: 'authMode', width: 165 },
  { title: '开放模型', dataIndex: 'modelCount', width: 95 },
  { title: '操作', dataIndex: 'action', width: 200 },
];

const modelColumns = [
  { title: '网关别名', dataIndex: 'gatewayModelId' },
  { title: '上游模型', dataIndex: 'upstreamModelName' },
  { title: '展示名', dataIndex: 'displayName' },
  { title: '输入单价', dataIndex: 'inputPricePerMillion', width: 90 },
  { title: '输出单价', dataIndex: 'outputPricePerMillion', width: 90 },
  { title: '默认', dataIndex: 'isDefault', width: 80 },
  { title: '治理操作', dataIndex: 'action', width: 160 },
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

async function onRotateMasterKey() {
  rotating.value = true;
  try {
    const res = await openworkAdminApi.rotateMasterKey();
    const d = res.data || {};
    message.success(`主密钥轮换完成（目标版本 ${d.targetKeyVersion || 'v1'}，共重加密 ${d.totalRotated ?? 0} 条记录）`);
    await loadProviders();
  } finally {
    rotating.value = false;
  }
}

const providerModalVisible = ref(false);
const providerForm = reactive({
  name: '',
  protocolFamily: 'openai_compat',
  authMode: 'org_api_key',
  baseUrl: '',
  apiKey: '',
});

async function submitCreateProvider() {
  await openworkAdminApi.createProvider(selectedOrgId.value, { ...providerForm });
  message.success('上游模型商已保存');
  providerModalVisible.value = false;
  Object.assign(providerForm, { name: '', protocolFamily: 'openai_compat', authMode: 'org_api_key', baseUrl: '', apiKey: '' });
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
const discovering = ref(false);
const discoverModalVisible = ref(false);
const batchImporting = ref(false);
const discoverKeyword = ref('');
const discoveredModels = ref<any[]>([]);
const selectedModelKeys = ref<string[]>([]);

const discoverColumns = [
  { title: '上游真实模型名', dataIndex: 'upstreamModelName', width: 220 },
  { title: '网关别名 (gwm_*)', dataIndex: 'suggestedGatewayModelId', width: 210 },
  { title: '前端展示名', dataIndex: 'displayName' },
  { title: '状态', dataIndex: 'alreadyAdded', width: 90 },
];

const filteredDiscoveredModels = computed(() => {
  const kw = discoverKeyword.value.trim().toLowerCase();
  if (!kw) return discoveredModels.value;
  return discoveredModels.value.filter(
    (m) =>
      m.upstreamModelName?.toLowerCase().includes(kw) ||
      m.displayName?.toLowerCase().includes(kw),
  );
});

async function onDiscoverModels() {
  if (!currentProvider.value) return;
  discovering.value = true;
  try {
    const res = await openworkAdminApi.discoverUpstreamModels(selectedOrgId.value, currentProvider.value.id);
    discoveredModels.value = (res.data || []).map((item: any) => ({ ...item }));
    selectedModelKeys.value = discoveredModels.value
      .filter((m) => !m.alreadyAdded)
      .slice(0, 10)
      .map((m) => m.upstreamModelName);
    discoverKeyword.value = '';
    discoverModalVisible.value = true;
    if (discoveredModels.value.length === 0) {
      message.warning('上游接口返回了空模型列表，你也可以选择手动添加');
    }
  } finally {
    discovering.value = false;
  }
}

async function submitBatchImport() {
  if (selectedModelKeys.value.length === 0) {
    message.warning('请至少勾选一个要导入的模型');
    return;
  }
  const picked = discoveredModels.value
    .filter((m) => selectedModelKeys.value.includes(m.upstreamModelName) && !m.alreadyAdded)
    .map((m) => ({
      gatewayModelId: m.suggestedGatewayModelId,
      upstreamModelName: m.upstreamModelName,
      displayName: m.displayName || m.upstreamModelName,
      inputPricePerMillion: 0,
      outputPricePerMillion: 0,
      isDefault: false,
    }));
  if (picked.length === 0) {
    discoverModalVisible.value = false;
    return;
  }
  batchImporting.value = true;
  try {
    const res = await openworkAdminApi.batchAddModels(selectedOrgId.value, currentProvider.value.id, picked);
    const count = Array.isArray(res.data) ? res.data.length : picked.length;
    message.success(`成功导入 ${count} 个模型到组织目录`);
    discoverModalVisible.value = false;
    await loadProviders();
  } finally {
    batchImporting.value = false;
  }
}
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

const currentModel = ref<any>(null);
const accessModalVisible = ref(false);
const accessRules = ref<any[]>([]);

async function openAccessModal(record: any) {
  currentModel.value = record;
  const res = await openworkAdminApi.listModelAccess(selectedOrgId.value, record.id);
  accessRules.value = (res.data || []).map((r: any) => ({
    subjectType: r.subjectType,
    subjectId: r.subjectId || '',
    allowFlag: r.allowFlag !== false,
  }));
  accessModalVisible.value = true;
}

async function submitAccessRules() {
  await openworkAdminApi.replaceModelAccess(selectedOrgId.value, currentModel.value.id, accessRules.value);
  message.success('模型访问权限规则已保存');
  accessModalVisible.value = false;
}

const routeModalVisible = ref(false);
const modelRoutes = ref<any[]>([]);

async function openRouteModal(record: any) {
  currentModel.value = record;
  const res = await openworkAdminApi.listModelRoutes(selectedOrgId.value, record.gatewayModelId);
  modelRoutes.value = (res.data || []).map((r: any) => ({
    providerId: r.providerId,
    upstreamModelId: r.upstreamModelId,
    priority: r.priority ?? 20,
    timeoutMs: r.timeoutMs ?? 30000,
    enabled: r.enabled !== false,
  }));
  routeModalVisible.value = true;
}

async function submitModelRoutes() {
  await openworkAdminApi.replaceModelRoutes(selectedOrgId.value, currentModel.value.gatewayModelId, modelRoutes.value);
  message.success('多上游降级路由已保存');
  routeModalVisible.value = false;
}

onMounted(init);
</script>
