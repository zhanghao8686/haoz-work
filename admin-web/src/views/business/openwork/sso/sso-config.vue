<template>
  <div>
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="当前管理组织" class="smart-query-form-item">
          <a-select v-model:value="selectedOrgId" style="width: 280px" @change="loadProviders">
            <a-select-option v-for="org in orgList" :key="org.id" :value="org.id">
              {{ org.name }} ({{ org.slug }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item class="smart-query-form-item">
          <a-button type="primary" @click="openModal()">
            <template #icon><PlusOutlined /></template>
            配置企业 SSO
          </a-button>
          <a-button class="smart-margin-left10" @click="loadProviders">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false" title="企业单点登录（OIDC：兼容飞书 / 钉钉 / Keycloak / Okta，密钥密文存库）">
      <a-table size="small" :loading="loading" :dataSource="list" :columns="columns" rowKey="id" bordered>
        <template #bodyCell="{ column, record }">
          <template v-if="column.dataIndex === 'protocol'">
            <a-tag color="blue">{{ String(record.protocol).toUpperCase() }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'hasClientSecret'">
            <a-tag :color="record.hasClientSecret ? 'gold' : 'default'">{{ record.hasClientSecret ? '已加密托管' : '未设置' }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">{{ record.enabled ? '启用' : '停用' }}</a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <a-button type="link" size="small" @click="openModal(record)">编辑</a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal v-model:open="modalOpen" title="配置企业单点登录（OIDC）" width="600px" @ok="handleSave">
      <a-form :model="form" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="协议">
          <a-select v-model:value="form.protocol">
            <a-select-option value="oidc">OIDC（推荐）</a-select-option>
            <a-select-option value="saml">SAML（预留结构）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="企业邮箱域名" required>
          <a-input v-model:value="form.emailDomain" placeholder="例如：company.com" />
        </a-form-item>
        <a-form-item label="OIDC Issuer URL" required>
          <a-input v-model:value="form.issuerUrl" placeholder="https://idp.company.com/realms/corp" />
        </a-form-item>
        <a-form-item label="Client ID" required>
          <a-input v-model:value="form.clientId" />
        </a-form-item>
        <a-form-item label="Client Secret">
          <a-input-password v-model:value="form.clientSecret" placeholder="留空则不修改；AES-256-GCM 加密存库" />
        </a-form-item>
        <a-form-item label="强制走 SSO">
          <a-switch v-model:checked="form.enforced" />
        </a-form-item>
        <a-form-item label="是否启用">
          <a-switch v-model:checked="form.enabled" />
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
const selectedOrgId = ref('');
const loading = ref(false);
const list = ref<any[]>([]);
const modalOpen = ref(false);
const form = reactive({ protocol: 'oidc', emailDomain: '', issuerUrl: '', clientId: '', clientSecret: '', enforced: false, enabled: true });

const columns = [
  { title: '协议', dataIndex: 'protocol', width: 90 },
  { title: '企业域名', dataIndex: 'emailDomain', width: 180 },
  { title: 'Issuer URL', dataIndex: 'issuerUrl', ellipsis: true },
  { title: 'Client ID', dataIndex: 'clientId', width: 180 },
  { title: 'Secret 托管', dataIndex: 'hasClientSecret', width: 110 },
  { title: '状态', dataIndex: 'enabled', width: 80 },
  { title: '操作', dataIndex: 'action', width: 80 },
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
    const res = await openworkAdminApi.listSsoProviders(selectedOrgId.value);
    list.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

function openModal(record?: any) {
  form.protocol = record?.protocol || 'oidc';
  form.emailDomain = record?.emailDomain || '';
  form.issuerUrl = record?.issuerUrl || '';
  form.clientId = record?.clientId || '';
  form.clientSecret = '';
  form.enforced = Boolean(record?.enforced);
  form.enabled = record ? Boolean(record.enabled) : true;
  modalOpen.value = true;
}

async function handleSave() {
  await openworkAdminApi.saveSsoProvider(selectedOrgId.value, {
    ...form,
    clientSecret: form.clientSecret.trim() || undefined,
  });
  message.success('SSO 配置已保存');
  modalOpen.value = false;
  await loadProviders();
}

onMounted(init);
</script>
