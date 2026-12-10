<template>
  <div>
    <!-- 查询栏（沿用 SmartAdmin 原生 smart-query-form 风格） -->
    <a-form class="smart-query-form">
      <a-row class="smart-query-form-row">
        <a-form-item label="组织名称 / Slug" class="smart-query-form-item">
          <a-input
            v-model:value="keyword"
            style="width: 240px"
            placeholder="输入组织名称或短标识搜索"
            allow-clear
            @press-enter="loadOrgs"
          />
        </a-form-item>
        <a-form-item class="smart-query-form-item smart-margin-left10">
          <a-button-group>
            <a-button type="primary" @click="loadOrgs">查询</a-button>
            <a-button @click="resetQuery">重置</a-button>
          </a-button-group>
        </a-form-item>
      </a-row>
    </a-form>

    <a-card size="small" :bordered="false">
      <a-row class="smart-table-btn-block">
        <div class="smart-table-operate-block">
          <a-button type="primary" @click="openCreateModal">新建企业组织</a-button>
        </div>
      </a-row>

      <a-table
        size="small"
        :loading="loading"
        :data-source="orgList"
        :columns="orgColumns"
        row-key="id"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ text, record, column }">
          <template v-if="column.dataIndex === 'status'">
            <a-tag :color="text === 'active' ? 'green' : text === 'suspended' ? 'orange' : 'default'">
              {{ text === 'active' ? '正常' : text === 'suspended' ? '已停用' : '已归档' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'seats'">
            <span>{{ record.activeMemberCount }} / {{ record.seatLimit }}</span>
            <a-progress
              :percent="Math.min(100, Math.round((record.activeMemberCount / Math.max(1, record.seatLimit)) * 100))"
              size="small"
              :show-info="false"
              style="width: 90px; margin-left: 8px"
            />
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate">
              <a-button type="link" size="small" @click="openMembersDrawer(record)">管理成员</a-button>
              <a-button type="link" size="small" @click="toggleOrgStatus(record)">
                {{ record.status === 'active' ? '停用' : '启用' }}
              </a-button>
            </div>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新建组织弹窗 -->
    <a-modal
      v-model:open="createVisible"
      title="新建企业组织"
      :confirm-loading="creating"
      @ok="submitCreateOrg"
    >
      <a-form :model="createForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="组织名称" required>
          <a-input v-model:value="createForm.name" placeholder="例如：浩子科技有限公司" />
        </a-form-item>
        <a-form-item label="组织短标识" required>
          <a-input v-model:value="createForm.slug" placeholder="英文/数字/中划线，如 haoz-tech" />
        </a-form-item>
        <a-form-item label="最大席位数" required>
          <a-input-number v-model:value="createForm.seatLimit" :min="1" :max="10000" style="width: 100%" />
        </a-form-item>
        <a-form-item label="所有者邮箱" required>
          <a-input v-model:value="createForm.ownerEmail" placeholder="owner@company.com" />
        </a-form-item>
        <a-form-item label="所有者姓名" required>
          <a-input v-model:value="createForm.ownerDisplayName" placeholder="例如：张总" />
        </a-form-item>
        <a-form-item label="初始密码" required>
          <a-input-password v-model:value="createForm.ownerPassword" placeholder="至少 6 位登录密码" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 组织成员管理抽屉 -->
    <a-drawer
      v-model:open="memberDrawerVisible"
      :title="`成员管理 - ${currentOrg?.name || ''}`"
      width="780"
    >
      <div style="margin-bottom: 12px; display: flex; justify-content: space-between; align-items: center">
        <span>当前组织 ID：<code>{{ currentOrg?.id }}</code></span>
        <a-button type="primary" @click="inviteModalVisible = true">邀请新成员</a-button>
      </div>

      <a-alert
        v-if="lastInviteUrl"
        type="success"
        show-icon
        closable
        style="margin-bottom: 12px"
        :message="`邀请链接已生成（仅展示这一次）：${lastInviteUrl}`"
      >
        <template #action>
          <a-button size="small" type="link" @click="copyInviteUrl">复制链接</a-button>
        </template>
      </a-alert>

      <a-table
        size="small"
        :loading="memberLoading"
        :data-source="memberList"
        :columns="memberColumns"
        row-key="memberId"
        bordered
        :pagination="false"
      >
        <template #bodyCell="{ text, record, column }">
          <template v-if="column.dataIndex === 'role'">
            <a-select
              :value="text"
              size="small"
              style="width: 100px"
              :disabled="record.status !== 'active'"
              @change="(val: string) => onChangeRole(record, val)"
            >
              <a-select-option value="owner">拥有者</a-select-option>
              <a-select-option value="admin">管理员</a-select-option>
              <a-select-option value="member">普通成员</a-select-option>
            </a-select>
          </template>
          <template v-if="column.dataIndex === 'status'">
            <a-tag :color="text === 'active' ? 'green' : 'red'">
              {{ text === 'active' ? '有效' : '已撤权' }}
            </a-tag>
          </template>
          <template v-if="column.dataIndex === 'action'">
            <div class="smart-table-operate" v-if="record.status === 'active'">
              <a-button type="link" size="small" @click="openResetPwd(record)">重置密码</a-button>
              <a-popconfirm
                title="撤销成员将同步吊销其名下全部 AI 网关密钥，确认继续？"
                @confirm="onRevokeMember(record)"
              >
                <a-button type="link" danger size="small">一键撤权</a-button>
              </a-popconfirm>
            </div>
          </template>
        </template>
      </a-table>
    </a-drawer>

    <!-- 邀请成员弹窗 -->
    <a-modal v-model:open="inviteModalVisible" title="邀请员工加入组织" @ok="submitInvite">
      <a-form :model="inviteForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="员工邮箱" required>
          <a-input v-model:value="inviteForm.email" placeholder="name@company.com" />
        </a-form-item>
        <a-form-item label="组织角色" required>
          <a-select v-model:value="inviteForm.role">
            <a-select-option value="member">普通成员</a-select-option>
            <a-select-option value="admin">管理员</a-select-option>
            <a-select-option value="owner">拥有者</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 重置密码弹窗 -->
    <a-modal v-model:open="resetPwdVisible" title="重置成员登录密码" @ok="submitResetPwd">
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="目标员工">
          <span>{{ resetTarget?.email }}</span>
        </a-form-item>
        <a-form-item label="新密码" required>
          <a-input-password v-model:value="newPassword" placeholder="请输入至少 6 位新密码" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi } from '/@/api/business/openwork/openwork-admin-api';

const keyword = ref('');
const loading = ref(false);
const orgList = ref<any[]>([]);

const orgColumns = [
  { title: '组织名称', dataIndex: 'name' },
  { title: '短标识 (Slug)', dataIndex: 'slug' },
  { title: '状态', dataIndex: 'status', width: 90 },
  { title: '席位占用', dataIndex: 'seats', width: 200 },
  { title: '创建时间', dataIndex: 'createTime', width: 170 },
  { title: '操作', dataIndex: 'action', width: 160 },
];

const memberColumns = [
  { title: '员工邮箱', dataIndex: 'email' },
  { title: '姓名', dataIndex: 'displayName', width: 110 },
  { title: '角色', dataIndex: 'role', width: 120 },
  { title: '状态', dataIndex: 'status', width: 85 },
  { title: '操作', dataIndex: 'action', width: 170 },
];

async function loadOrgs() {
  loading.value = true;
  try {
    const res = await openworkAdminApi.listOrgs(keyword.value || undefined);
    orgList.value = res.data || [];
  } finally {
    loading.value = false;
  }
}

function resetQuery() {
  keyword.value = '';
  loadOrgs();
}

const createVisible = ref(false);
const creating = ref(false);
const createForm = reactive({
  name: '',
  slug: '',
  seatLimit: 50,
  ownerEmail: '',
  ownerDisplayName: '',
  ownerPassword: '',
});

function openCreateModal() {
  Object.assign(createForm, { name: '', slug: '', seatLimit: 50, ownerEmail: '', ownerDisplayName: '', ownerPassword: '' });
  createVisible.value = true;
}

async function submitCreateOrg() {
  creating.value = true;
  try {
    await openworkAdminApi.createOrg({ ...createForm });
    message.success('组织创建成功');
    createVisible.value = false;
    await loadOrgs();
  } finally {
    creating.value = false;
  }
}

async function toggleOrgStatus(record: any) {
  const nextStatus = record.status === 'active' ? 'suspended' : 'active';
  await openworkAdminApi.updateOrg({ organizationId: record.id, status: nextStatus });
  message.success(nextStatus === 'active' ? '组织已启用' : '组织已停用');
  await loadOrgs();
}

const memberDrawerVisible = ref(false);
const memberLoading = ref(false);
const currentOrg = ref<any>(null);
const memberList = ref<any[]>([]);
const lastInviteUrl = ref('');

async function openMembersDrawer(org: any) {
  currentOrg.value = org;
  lastInviteUrl.value = '';
  memberDrawerVisible.value = true;
  await loadMembers();
}

async function loadMembers() {
  if (!currentOrg.value) return;
  memberLoading.value = true;
  try {
    const res = await openworkAdminApi.listMembers(currentOrg.value.id);
    memberList.value = res.data || [];
  } finally {
    memberLoading.value = false;
  }
}

const inviteModalVisible = ref(false);
const inviteForm = reactive({ email: '', role: 'member' });

async function submitInvite() {
  if (!currentOrg.value) return;
  const res = await openworkAdminApi.inviteMember(currentOrg.value.id, { ...inviteForm });
  const backendOrigin = import.meta.env.VITE_APP_API_URL || window.location.origin;
  lastInviteUrl.value = backendOrigin.replace(/\/$/, '') + res.data.inviteUrl;
  inviteModalVisible.value = false;
  inviteForm.email = '';
  message.success('邀请链接已生成，请复制发给员工');
}

async function copyInviteUrl() {
  if (!lastInviteUrl.value) return;
  await navigator.clipboard.writeText(lastInviteUrl.value);
  message.success('已复制邀请链接');
}

async function onChangeRole(record: any, role: string) {
  await openworkAdminApi.updateMemberRole(currentOrg.value.id, { userId: record.userId, role });
  message.success('角色已更新');
  await loadMembers();
}

const resetPwdVisible = ref(false);
const resetTarget = ref<any>(null);
const newPassword = ref('');

function openResetPwd(record: any) {
  resetTarget.value = record;
  newPassword.value = '';
  resetPwdVisible.value = true;
}

async function submitResetPwd() {
  await openworkAdminApi.resetMemberPassword(currentOrg.value.id, {
    userId: resetTarget.value.userId,
    newPassword: newPassword.value,
  });
  message.success('密码已重置');
  resetPwdVisible.value = false;
}

async function onRevokeMember(record: any) {
  await openworkAdminApi.revokeMember(currentOrg.value.id, record.userId);
  message.success('已撤销成员资格并吊销其网关密钥');
  await loadMembers();
  await loadOrgs();
}

onMounted(loadOrgs);
</script>
