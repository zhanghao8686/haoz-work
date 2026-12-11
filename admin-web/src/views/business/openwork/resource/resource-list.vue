<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select
            v-model:value="selectedOrgId"
            style="width: 280px"
            placeholder="请选择组织"
            @change="loadResources"
          >
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="资源类型" class="smart-query-form-item">
          <a-select v-model:value="filterType" style="width: 150px" allow-clear placeholder="全部类型">
            <a-select-option value="skill">技能（Skill）</a-select-option>
            <a-select-option value="plugin">插件（Plugin）</a-select-option>
            <a-select-option value="mcp">MCP 连接</a-select-option>
            <a-select-option value="prompt">提示词（Prompt）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button type="primary" @click="openModal()">
            <template #icon><PlusOutlined /></template>
            新增受管资源
          </a-button>
          <a-button class="smart-margin-left10" @click="loadResources">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="企业受管资源列表（下发至员工客户端，凭据密文托管）">
      <a-table
        size="small"
        :loading="loading"
        :dataSource="filteredList"
        :columns="columns"
        rowKey="id"
        bordered
        :pagination="{ pageSize: 15 }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'resourceType'">
            <a-tag :color="typeColor(record.resourceType)">{{ typeLabel(record.resourceType) }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'hasSecret'">
            <a-tag :color="record.hasSecret ? 'gold' : 'default'">
              {{ record.hasSecret ? '已加密托管' : '无凭据' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">
              {{ record.enabled ? '启用中' : '已停用' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button type="link" size="small" @click="openModal(record)">编辑</a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal
      v-model:open="modalOpen"
      :title="editForm.isEdit ? '编辑受管资源' : '新增受管资源'"
      width="620px"
      :confirm-loading="saving"
      @ok="handleSave"
    >
      <a-form :model="editForm" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="资源类型" required>
          <a-select v-model:value="editForm.resourceType" :disabled="editForm.isEdit">
            <a-select-option value="skill">技能（Skill）</a-select-option>
            <a-select-option value="plugin">插件（Plugin）</a-select-option>
            <a-select-option value="mcp">MCP 连接</a-select-option>
            <a-select-option value="prompt">提示词（Prompt）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="唯一标识" required>
          <a-input
            v-model:value="editForm.resourceKey"
            :disabled="editForm.isEdit"
            placeholder="例如：company-code-review 或 internal-jira-mcp"
          />
        </a-form-item>
        <a-form-item label="展示名称" required>
          <a-input v-model:value="editForm.name" placeholder="员工客户端看到的资源名称" />
        </a-form-item>
        <a-form-item label="版本号">
          <a-input v-model:value="editForm.version" placeholder="例如：1.0.0" />
        </a-form-item>
        <a-form-item label="配置载荷(JSON)">
          <a-textarea
            v-model:value="editForm.payloadText"
            :rows="6"
            placeholder='{"description": "说明", "content": "..."}'
          />
        </a-form-item>
        <a-form-item label="关联密钥(可选)">
          <a-input-password
            v-model:value="editForm.secret"
            placeholder="留空则不修改已有密钥；写入后 AES-256-GCM 加密存库"
          />
        </a-form-item>
        <a-form-item label="是否启用">
          <a-switch v-model:checked="editForm.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref<string>('');
const filterType = ref<string | undefined>(undefined);
const loading = ref(false);
const resourceList = ref<any[]>([]);

const modalOpen = ref(false);
const saving = ref(false);
const editForm = reactive({
  isEdit: false,
  resourceType: 'skill',
  resourceKey: '',
  name: '',
  version: '1.0.0',
  payloadText: '{}',
  secret: '',
  enabled: true,
});

const columns = [
  { title: '类型', dataIndex: 'resourceType', width: 110 },
  { title: '唯一标识', dataIndex: 'resourceKey', width: 200 },
  { title: '展示名称', dataIndex: 'name', width: 180 },
  { title: '版本', dataIndex: 'version', width: 90 },
  { title: '凭据托管', dataIndex: 'hasSecret', width: 120 },
  { title: '状态', dataIndex: 'enabled', width: 90 },
  { title: '操作', dataIndex: 'action', width: 90 },
];

const filteredList = computed(() => {
  if (!filterType.value) return resourceList.value;
  return resourceList.value.filter((item) => item.resourceType === filterType.value);
});

function typeLabel(t: string) {
  const map: Record<string, string> = { skill: '技能', plugin: '插件', mcp: 'MCP', prompt: '提示词' };
  return map[t] || t;
}

function typeColor(t: string) {
  const map: Record<string, string> = { skill: 'blue', plugin: 'purple', mcp: 'cyan', prompt: 'green' };
  return map[t] || 'default';
}

async function loadOrgs() {
  const res = await openworkAdminApi.listOrgs();
  orgList.value = res.data || [];
  if (orgList.value.length > 0 && !selectedOrgId.value) {
    selectedOrgId.value = orgList.value[0].id;
    await loadResources();
  }
}

async function loadResources() {
  if (!selectedOrgId.value) return;
  loading.value = true;
  try {
    const res = await openworkAdminApi.listResources(selectedOrgId.value);
    resourceList.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

function openModal(record?: any) {
  if (!selectedOrgId.value) {
    message.warning('请先选择组织');
    return;
  }
  if (record) {
    editForm.isEdit = true;
    editForm.resourceType = record.resourceType;
    editForm.resourceKey = record.resourceKey;
    editForm.name = record.name;
    editForm.version = record.version || '1.0.0';
    editForm.payloadText = JSON.stringify(record.payload || {}, null, 2);
    editForm.secret = '';
    editForm.enabled = Boolean(record.enabled);
  } else {
    editForm.isEdit = false;
    editForm.resourceType = filterType.value || 'skill';
    editForm.resourceKey = '';
    editForm.name = '';
    editForm.version = '1.0.0';
    editForm.payloadText = '{\n  "description": ""\n}';
    editForm.secret = '';
    editForm.enabled = true;
  }
  modalOpen.value = true;
}

async function handleSave() {
  if (!editForm.resourceKey.trim() || !editForm.name.trim()) {
    message.warning('请填写唯一标识与展示名称');
    return;
  }
  let payloadObj: Record<string, any> = {};
  try {
    payloadObj = editForm.payloadText.trim() ? JSON.parse(editForm.payloadText) : {};
  } catch {
    message.error('配置载荷必须是合法的 JSON 对象');
    return;
  }
  saving.value = true;
  try {
    await openworkAdminApi.upsertResource(selectedOrgId.value, {
      resourceType: editForm.resourceType,
      resourceKey: editForm.resourceKey.trim(),
      name: editForm.name.trim(),
      version: editForm.version.trim() || '1.0.0',
      payload: payloadObj,
      secret: editForm.secret.trim() ? editForm.secret.trim() : undefined,
      enabled: editForm.enabled,
    });
    message.success('受管资源已保存');
    modalOpen.value = false;
    await loadResources();
  } finally {
    saving.value = false;
  }
}

onMounted(loadOrgs);
</script>
