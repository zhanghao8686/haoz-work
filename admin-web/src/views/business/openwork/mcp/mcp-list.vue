<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select
            v-model:value="selectedOrgId"
            style="width: 280px"
            placeholder="请选择组织"
            @change="loadConnections"
          >
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button type="primary" @click="openSaveModal()">
            <template #icon><PlusOutlined /></template>
            新建 MCP 连接
          </a-button>
          <a-button class="smart-margin-left10" @click="loadConnections">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="企业受管 MCP 连接（支持能力探测、连通校验与组织共享加密凭据）">
      <a-table
        size="small"
        :loading="loading"
        :dataSource="connectionList"
        :columns="columns"
        rowKey="id"
        bordered
        :pagination="{ pageSize: 15 }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'authMode'">
            <a-tag color="blue">{{ authModeLabel(record.authMode) }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'credentialStatus'">
            <a-tag :color="record.credentialStatus === 'ready' ? 'green' : 'orange'">
              {{ credStatusLabel(record.credentialStatus) }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">
              {{ record.enabled ? '启用' : '停用' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button type="link" size="small" @click="handleCheck(record)">测连通</a-button>
              <a-button type="link" size="small" @click="openCredModal(record)">共享凭据</a-button>
              <a-button type="link" size="small" @click="openSaveModal(record)">编辑</a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal
      v-model:open="saveModalOpen"
      :title="saveForm.isEdit ? '编辑 MCP 连接' : '新建企业 MCP 连接'"
      width="640px"
      :confirm-loading="saving"
      @ok="handleSave"
    >
      <a-form :model="saveForm" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item v-if="!saveForm.isEdit && presetList.length > 0" label="快速套用预设">
          <a-select placeholder="可选：从常用 MCP 预设一键填充" allow-clear @change="applyPreset">
            <a-select-option v-for="p in presetList" :key="p.slug" :value="p.slug">
              {{ p.name }} — {{ p.description }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="展示名称" required>
          <a-input v-model:value="saveForm.name" placeholder="例如：企业 Jira MCP" />
        </a-form-item>
        <a-form-item label="唯一标识" required>
          <a-input v-model:value="saveForm.slug" :disabled="saveForm.isEdit" placeholder="例如：jira-mcp" />
        </a-form-item>
        <a-form-item label="端点 URL" required>
          <a-input-search
            v-model:value="saveForm.endpointUrl"
            placeholder="https://mcp.company.com/mcp"
            enter-button="一键探测"
            :loading="discovering"
            @search="handleDiscover"
          />
        </a-form-item>
        <a-form-item label="传输协议">
          <a-select v-model:value="saveForm.transportType">
            <a-select-option value="streamable_http">Streamable HTTP</a-select-option>
            <a-select-option value="sse">SSE</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="鉴权模式">
          <a-select v-model:value="saveForm.authMode">
            <a-select-option value="none">无鉴权</a-select-option>
            <a-select-option value="shared_api_key">组织共享 API Key</a-select-option>
            <a-select-option value="member_api_key">成员个人 API Key</a-select-option>
            <a-select-option value="member_oauth">成员 OAuth2 PKCE</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="saveForm.authMode === 'member_oauth'" label="OAuth 配置(JSON)">
          <a-textarea
            v-model:value="saveForm.oauthConfigText"
            :rows="4"
            placeholder='{"authorizationUrl":"...","tokenUrl":"...","clientId":"...","scope":"read"}'
          />
        </a-form-item>
        <a-form-item v-if="saveForm.authMode === 'member_oauth'" label="OAuth Secret">
          <a-input-password v-model:value="saveForm.oauthClientSecret" placeholder="可选，AES-256-GCM 加密存库" />
        </a-form-item>
        <a-form-item label="是否启用">
          <a-switch v-model:checked="saveForm.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal
      v-model:open="credModalOpen"
      title="配置组织共享 MCP 凭据（密文托管，不回显明文）"
      :confirm-loading="savingCred"
      @ok="handleSaveSharedCred"
    >
      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="目标连接">
          <span>{{ credTarget?.name }} ({{ credTarget?.slug }})</span>
        </a-form-item>
        <a-form-item label="API Key / Token" required>
          <a-input-password v-model:value="sharedApiKey" placeholder="输入新的共享密钥（覆盖旧值）" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const loading = ref(false);
const connectionList = ref<any[]>([]);
const presetList = ref<any[]>([]);

const saveModalOpen = ref(false);
const saving = ref(false);
const discovering = ref(false);
const saveForm = reactive({
  isEdit: false,
  name: '',
  slug: '',
  endpointUrl: '',
  transportType: 'streamable_http',
  authMode: 'none',
  oauthConfigText: '{}',
  oauthClientSecret: '',
  enabled: true,
});

const credModalOpen = ref(false);
const savingCred = ref(false);
const credTarget = ref<any>(null);
const sharedApiKey = ref('');

const columns = [
  { title: '名称', dataIndex: 'name', width: 160 },
  { title: '标识', dataIndex: 'slug', width: 140 },
  { title: '端点 URL', dataIndex: 'endpointUrl', ellipsis: true },
  { title: '协议', dataIndex: 'transportType', width: 120 },
  { title: '鉴权模式', dataIndex: 'authMode', width: 130 },
  { title: '凭据状态', dataIndex: 'credentialStatus', width: 120 },
  { title: '状态', dataIndex: 'enabled', width: 80 },
  { title: '操作', dataIndex: 'action', width: 200 },
];

function authModeLabel(mode: string) {
  const m: Record<string, string> = {
    none: '无鉴权',
    shared_api_key: '组织共享 Key',
    member_api_key: '成员个人 Key',
    member_oauth: '成员 OAuth2',
  };
  return m[mode] || mode;
}

function credStatusLabel(st: string) {
  const m: Record<string, string> = {
    ready: '已就绪',
    org_credential_missing: '缺共享凭据',
    member_auth_required: '待员工授权',
  };
  return m[st] || st;
}

async function init() {
  const [orgRes, presetRes] = await Promise.all([
    openworkAdminApi.listOrgs(),
    openworkAdminApi.listMcpPresets(),
  ]);
  orgList.value = orgRes.data || [];
  presetList.value = presetRes.data || [];
  if (orgList.value.length > 0) {
    selectedOrgId.value = orgList.value[0].id;
    await loadConnections();
  }
}

async function loadConnections() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listMcpConnections(selectedOrgId.value);
    connectionList.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

function applyPreset(slug: string) {
  const found = presetList.value.find((p) => p.slug === slug);
  if (!found) return;
  saveForm.name = found.name;
  saveForm.slug = found.slug;
  saveForm.endpointUrl = found.endpointUrl;
  saveForm.transportType = found.transportType;
  saveForm.authMode = found.authMode;
}

function openSaveModal(record?: any) {
  if (!selectedOrgId.value) {
    message.warning('请先选择组织');
    return;
  }
  if (record) {
    saveForm.isEdit = true;
    saveForm.name = record.name;
    saveForm.slug = record.slug;
    saveForm.endpointUrl = record.endpointUrl;
    saveForm.transportType = record.transportType || 'streamable_http';
    saveForm.authMode = record.authMode || 'none';
    saveForm.oauthConfigText = JSON.stringify(record.oauthConfig || {}, null, 2);
    saveForm.oauthClientSecret = '';
    saveForm.enabled = Boolean(record.enabled);
  } else {
    saveForm.isEdit = false;
    saveForm.name = '';
    saveForm.slug = '';
    saveForm.endpointUrl = '';
    saveForm.transportType = 'streamable_http';
    saveForm.authMode = 'none';
    saveForm.oauthConfigText = '{}';
    saveForm.oauthClientSecret = '';
    saveForm.enabled = true;
  }
  saveModalOpen.value = true;
}

async function handleDiscover() {
  if (!saveForm.endpointUrl.trim()) {
    message.warning('请先输入端点 URL');
    return;
  }
  discovering.value = true;
  try {
    const res = await openworkAdminApi.discoverMcp(saveForm.endpointUrl.trim());
    const d = res.data;
    if (d?.reachable) {
      saveForm.transportType = d.transportType || saveForm.transportType;
      if (d.oauthDetected) {
        saveForm.authMode = 'member_oauth';
        if (d.oauthMetadata) {
          saveForm.oauthConfigText = JSON.stringify(d.oauthMetadata, null, 2);
        }
      }
      message.success(`探测成功（HTTP ${d.httpStatus}，协议 ${d.transportType}）`);
    } else {
      message.warning(d?.message || '目标端点不可达');
    }
  } finally {
    discovering.value = false;
  }
}

async function handleSave() {
  if (!saveForm.name.trim() || !saveForm.slug.trim() || !saveForm.endpointUrl.trim()) {
    message.warning('请填写名称、标识与端点 URL');
    return;
  }
  let oauthConfig: Record<string, any> | undefined;
  if (saveForm.authMode === 'member_oauth' && saveForm.oauthConfigText.trim()) {
    try {
      oauthConfig = JSON.parse(saveForm.oauthConfigText);
    } catch {
      message.error('OAuth 配置必须是合法 JSON');
      return;
    }
  }
  saving.value = true;
  try {
    await openworkAdminApi.saveMcpConnection(selectedOrgId.value, {
      name: saveForm.name.trim(),
      slug: saveForm.slug.trim(),
      endpointUrl: saveForm.endpointUrl.trim(),
      transportType: saveForm.transportType,
      authMode: saveForm.authMode,
      oauthConfig,
      oauthClientSecret: saveForm.oauthClientSecret.trim() || undefined,
      enabled: saveForm.enabled,
    });
    message.success('MCP 连接已保存');
    saveModalOpen.value = false;
    await loadConnections();
  } finally {
    saving.value = false;
  }
}

async function handleCheck(record: any) {
  const res = await openworkAdminApi.checkMcpConnection(selectedOrgId.value, record.id);
  const d = res.data;
  if (d?.reachable) {
    message.success(`连通正常（HTTP ${d.httpStatus}，耗时 ${d.latencyMs}ms）`);
  } else {
    message.error(d?.message || '连通失败');
  }
}

function openCredModal(record: any) {
  credTarget.value = record;
  sharedApiKey.value = '';
  credModalOpen.value = true;
}

async function handleSaveSharedCred() {
  if (!sharedApiKey.value.trim()) {
    message.warning('请输入共享 API Key');
    return;
  }
  savingCred.value = true;
  try {
    await openworkAdminApi.saveMcpSharedCredential(selectedOrgId.value, credTarget.value.id, sharedApiKey.value.trim());
    message.success('共享凭据已加密保存');
    credModalOpen.value = false;
    await loadConnections();
  } finally {
    savingCred.value = false;
  }
}

onMounted(init);
</script>
