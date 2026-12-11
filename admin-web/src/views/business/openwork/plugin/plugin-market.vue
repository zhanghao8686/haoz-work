<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select v-model:value="selectedOrgId" style="width: 280px" @change="loadAll">
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button type="primary" @click="openPluginModal()">
            <template #icon><PlusOutlined /></template>
            发布企业插件
          </a-button>
          <a-button class="smart-margin-left10" @click="marketModalOpen = true">新建内部市场</a-button>
          <a-button class="smart-margin-left10" @click="loadAll">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="企业受管插件列表（支持归档恢复、MCP 绑定与成员/角色细粒度授权）">
      <a-table size="small" :loading="loading" :dataSource="pluginList" :columns="columns" rowKey="id" bordered>
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'accessMode'">
            <a-tag :color="record.accessMode === 'org_all' ? 'blue' : 'orange'">
              {{ record.accessMode === 'org_all' ? '全员可见' : '按授权可见' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'status'">
            <a-tag :color="record.status === 'active' ? 'green' : 'default'">
              {{ record.status === 'active' ? '已发布' : '已归档' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button type="link" size="small" @click="openGrantModal(record)">授权管理</a-button>
              <a-button type="link" size="small" @click="openPluginModal(record)">编辑</a-button>
              <a-button type="link" size="small" @click="toggleStatus(record)">
                {{ record.status === 'active' ? '归档' : '恢复' }}
              </a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal v-model:open="pluginModalOpen" title="保存企业插件" width="600px" @ok="handleSavePlugin">
      <a-form :model="pluginForm" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="所属市场">
          <a-select v-model:value="pluginForm.marketplaceId" allow-clear placeholder="可选：挂载到内部市场">
            <a-select-option v-for="m in marketList" :key="m.id" :value="m.id">{{ m.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="插件标识" required>
          <a-input v-model:value="pluginForm.slug" placeholder="例如：code-review-kit" />
        </a-form-item>
        <a-form-item label="展示名称" required>
          <a-input v-model:value="pluginForm.name" placeholder="例如：代码审查工具包" />
        </a-form-item>
        <a-form-item label="版本号">
          <a-input v-model:value="pluginForm.version" />
        </a-form-item>
        <a-form-item label="访问策略">
          <a-select v-model:value="pluginForm.accessMode">
            <a-select-option value="org_all">全员可见</a-select-option>
            <a-select-option value="restricted">仅指定成员/角色可见</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="功能描述">
          <a-input v-model:value="pluginForm.description" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="marketModalOpen" title="新建企业内部插件市场" @ok="handleSaveMarket">
      <a-form :model="marketForm" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="市场标识" required><a-input v-model:value="marketForm.slug" /></a-form-item>
        <a-form-item label="市场名称" required><a-input v-model:value="marketForm.name" /></a-form-item>
        <a-form-item label="描述"><a-input v-model:value="marketForm.description" /></a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="grantModalOpen" :title="`插件授权管理 - ${grantTarget?.name || ''}`" :footer="null" width="600px">
      <a-space style="margin-bottom: 12px">
        <a-select v-model:value="grantForm.subjectType" style="width: 110px">
          <a-select-option value="role">按角色</a-select-option>
          <a-select-option value="user">按成员ID</a-select-option>
        </a-select>
        <a-input v-model:value="grantForm.subjectId" style="width: 240px" placeholder="角色名（如 member）或成员 usr_*" />
        <a-button type="primary" @click="handleGrant">添加授权</a-button>
      </a-space>
      <a-table
        size="small"
        :dataSource="grantTarget?.accessGrants || []"
        :columns="grantColumns"
        rowKey="id"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'action'">
            <a-button type="link" danger size="small" @click="handleRevokeGrant(record.id)">撤销</a-button>
          </template>
        </template>
      </a-table>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const orgList = ref<any[]>([]);
const selectedOrgId = ref('');
const loading = ref(false);
const pluginList = ref<any[]>([]);
const marketList = ref<any[]>([]);

const pluginModalOpen = ref(false);
const pluginForm = reactive({ marketplaceId: undefined as any, slug: '', name: '', version: '1.0.0', accessMode: 'org_all', description: '' });

const marketModalOpen = ref(false);
const marketForm = reactive({ slug: '', name: '', description: '' });

const grantModalOpen = ref(false);
const grantTarget = ref<any>(null);
const grantForm = reactive({ subjectType: 'role', subjectId: 'member' });

const columns = [
  { title: '插件名称', dataIndex: 'name', width: 180 },
  { title: '标识', dataIndex: 'slug', width: 160 },
  { title: '版本', dataIndex: 'version', width: 90 },
  { title: '访问策略', dataIndex: 'accessMode', width: 120 },
  { title: '状态', dataIndex: 'status', width: 90 },
  { title: '描述', dataIndex: 'description', ellipsis: true },
  { title: '操作', dataIndex: 'action', width: 200 },
];

const grantColumns = [
  { title: '主体类型', dataIndex: 'subjectType', width: 100 },
  { title: '主体标识', dataIndex: 'subjectId' },
  { title: '授权时间', dataIndex: 'createTime', width: 180 },
  { title: '操作', dataIndex: 'action', width: 80 },
];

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
  loading.value = true;
  try {
    const [pRes, mRes] = await Promise.all([
      openworkAdminApi.listPlugins(selectedOrgId.value),
      openworkAdminApi.listMarketplaces(selectedOrgId.value),
    ]);
    pluginList.value = pRes.data || [];
    marketList.value = mRes.data || [];
    if (grantTarget.value) {
      grantTarget.value = pluginList.value.find((p) => p.id === grantTarget.value.id) || null;
    }
  } finally {
    loading.value = false;
  }
}

function openPluginModal(record?: any) {
  pluginForm.marketplaceId = record?.marketplaceId || undefined;
  pluginForm.slug = record?.slug || '';
  pluginForm.name = record?.name || '';
  pluginForm.version = record?.version || '1.0.0';
  pluginForm.accessMode = record?.accessMode || 'org_all';
  pluginForm.description = record?.description || '';
  pluginModalOpen.value = true;
}

async function handleSavePlugin() {
  await openworkAdminApi.savePlugin(selectedOrgId.value, { ...pluginForm });
  message.success('插件已保存');
  pluginModalOpen.value = false;
  await loadAll();
}

async function handleSaveMarket() {
  await openworkAdminApi.saveMarketplace(selectedOrgId.value, { ...marketForm });
  message.success('内部市场已创建');
  marketModalOpen.value = false;
  await loadAll();
}

async function toggleStatus(record: any) {
  const next = record.status === 'active' ? 'archived' : 'active';
  await openworkAdminApi.updatePluginStatus(selectedOrgId.value, record.id, next);
  message.success(next === 'active' ? '已恢复发布' : '已归档');
  await loadAll();
}

function openGrantModal(record: any) {
  grantTarget.value = record;
  grantModalOpen.value = true;
}

async function handleGrant() {
  if (!grantForm.subjectId.trim()) return;
  await openworkAdminApi.grantPluginAccess(selectedOrgId.value, grantTarget.value.id, { ...grantForm });
  message.success('授权成功');
  await loadAll();
}

async function handleRevokeGrant(grantId: string) {
  await openworkAdminApi.revokePluginAccess(selectedOrgId.value, grantTarget.value.id, grantId);
  message.success('已撤销授权');
  await loadAll();
}

onMounted(init);
</script>
