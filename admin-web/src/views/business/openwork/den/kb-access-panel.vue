<template>
  <section class="access">
    <div class="line">
      <strong>{{ kb.visibility === 'all_members' ? '全员可用' : '指定权限' }}</strong>
      <a-tag>{{ archived ? '已归档' : '已启用' }} · v{{ kb.revision }}</a-tag>
      <span class="grow"></span>
      <a-button :danger="!archived" :disabled="conflict" @click="openChange(true)">{{ archived ? '恢复' : '归档' }}</a-button>
      <a-button type="primary" :disabled="conflict || archived" @click="openChange(false)">修改授权</a-button>
    </div>
    <a-alert v-if="conflict" type="warning" show-icon message="知识库已被修改，请重新加载后核对范围。">
      <template #action><a-button size="small" @click="emit('reload')">重新加载</a-button></template>
    </a-alert>
    <a-alert v-if="!directory" type="info" show-icon message="没有成员目录权限，无法查看个人授权和登录终端。" />
    <ResourceReceipts v-else-if="!conflict" kind="kb" :id="kb.id" :revision="kb.revision" :org-id="orgId"
      :key="kb.revision" @conflict="conflict = true" />
    <a-drawer :open="open" :title="`${action} · ${kb.name}`" width="min(500px, 100vw)" :closable="!busy"
      :mask-closable="!busy" :keyboard="!busy" @close="close">
      <a-form layout="vertical" :disabled="busy || !!impact" v-if="!changeStatus">
        <a-form-item label="使用范围">
          <a-radio-group v-model:value="draft.visibility">
            <a-radio value="restricted">指定权限</a-radio>
            <a-radio value="all_members">全员可用</a-radio>
          </a-radio-group>
        </a-form-item>
        <template v-if="draft.visibility === 'restricted'">
          <a-form-item label="按组织角色">
            <a-checkbox-group v-model:value="draft.roles" :options="roleOptions" />
          </a-form-item>
          <a-form-item v-if="directory" label="按指定成员">
            <a-select mode="multiple" v-model:value="draft.userIds" :options="members" show-search
              option-filter-prop="label" placeholder="搜索成员姓名或邮箱" allow-clear />
          </a-form-item>
          <a-alert v-else message="仅修改角色，已存在的指定成员保持不变。" type="info" />
        </template>
      </a-form>
      <p v-else>{{ archived ? '按原有授权范围恢复访问。' : '归档后立即停止员工访问，保留文档和授权规则。' }}</p>
      <a-alert v-if="problem" type="error" :message="problem" show-icon />
      <div v-if="impact" class="impact">
        <strong>变更后范围内 {{ impact.total }} 人</strong>
        <p>新增 {{ impact.added }} 人 · 失去访问 {{ impact.removed }} 人</p>
        <p>仍有其他授权来源 {{ impact.retainedByOtherSource }} 人</p>
        <a-alert v-if="Number(impact.total) === 0" type="warning" message="变更后无人可读，请确认。" show-icon />
      </div>
      <template #footer>
        <div class="line end">
          <a-button :disabled="busy" @click="close">取消</a-button>
          <a-button v-if="impact && !changeStatus" :disabled="busy" @click="impact = null">返回修改</a-button>
          <a-button v-if="!impact" type="primary" :disabled="!canPreview" :loading="busy" @click="preview">预览影响</a-button>
          <a-button v-else type="primary" :danger="Number(impact.total) === 0" :loading="busy" @click="save">
            {{ changeStatus ? '确认' + action : Number(impact.total) === 0 ? '确认撤至无人' : '确认保存' }}
          </a-button>
        </div>
      </template>
    </a-drawer>
  </section>
</template>

<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';
import ResourceReceipts from '../resource/resource-receipts.vue';

type Kb = { id: string; name: string; status: string; revision: string; visibility: string; roles: string[]; userIds?: string[] };
type Impact = { total: number; added: number; removed: number; retainedByOtherSource: number };
const props = defineProps<{ orgId: string; kb: Kb; directory: boolean }>();
const emit = defineEmits<{ changed: [kb: Kb]; reload: [] }>();
const roles: Record<string, string> = { owner: '所有者', admin: '管理员', member: '普通成员' };
const roleOptions = Object.entries(roles).map(([value, label]) => ({ value, label }));
const conflict = ref(false);
const busy = ref(false);
const open = ref(false);
const problem = ref('');
const changeStatus = ref(false);
const archived = computed(() => props.kb.status === 'archived');
const action = computed(() => changeStatus.value ? (archived.value ? '恢复' : '归档') : '修改授权');
const members = ref<{ label: string; value: string }[]>([]);
const canPreview = ref(false);
const draft = reactive({ visibility: 'restricted', roles: [] as string[], userIds: [] as string[] });
const impact = ref<Impact | null>(null);
let proposed: Record<string, unknown> = {};
let disposed = false;

/** 版本冲突只能重新读取，不能自动覆盖。 */
function fail(error: any) {
  if (error?.data?.code === 30901) {
    conflict.value = true;
    open.value = false;
  } else {
    problem.value = '操作未完成，请重新核对权限和当前版本。';
  }
}

/** 关闭即废弃预览结果，下一次以最新授权为准。 */
function close() {
  if (!busy.value) open.value = false;
}

/** 成员列表按需加载，不用成员关系号代替用户标识。 */
async function openChange(statusOnly: boolean) {
  changeStatus.value = statusOnly;
  draft.visibility = props.kb.visibility;
  draft.roles = [...props.kb.roles];
  draft.userIds = [...(props.kb.userIds || [])];
  problem.value = '';
  impact.value = null;
  open.value = true;
  canPreview.value = true;
  if (statusOnly) return preview();
  if (!props.directory) return;
  busy.value = true;
  try {
    const { data } = await api.listMembers(props.orgId);
    members.value = data.filter((member: { status: string }) => member.status === 'active').map((member: { displayName: string; email: string; userId: string }) => ({
      label: `${member.displayName} (${member.email})`, value: member.userId,
    }));
    if (!Array.isArray(props.kb.userIds)) throw new Error('成员范围不可读');
  } catch (error) {
    canPreview.value = false;
    fail(error);
  } finally {
    busy.value = false;
  }
}

/** 保存使用这次已预览的请求，不二次读取可变化的表单。 */
async function preview() {
  if (busy.value || !canPreview.value) return;
  const restricted = draft.visibility === 'restricted';
  proposed = { expectedRevision: props.kb.revision };
  if (changeStatus.value) proposed.status = archived.value ? 'active' : 'archived';
  else {
    proposed.visibility = draft.visibility;
    proposed.roles = restricted ? [...draft.roles] : [];
    if (props.directory) proposed.userIds = restricted ? [...draft.userIds] : [];
  }
  busy.value = true;
  problem.value = '';
  try {
    const { data } = await api.previewKbAccess(props.orgId, props.kb.id, proposed);
    if (![data.total, data.added, data.removed, data.retainedByOtherSource].every(Number.isInteger)) throw new Error('影响预览不完整');
    impact.value = data;
  } catch (error) {
    fail(error);
  } finally {
    busy.value = false;
  }
}

/** 后台写入成功不等于客户端同步成功。 */
async function save() {
  if (!impact.value || busy.value || conflict.value) return;
  busy.value = true;
  try {
    const { data } = await api.updateKb(props.orgId, props.kb.id, proposed);
    if (disposed) return;
    message.success(data.revision === props.kb.revision ? '范围未变化' : '已保存，终端状态以回执为准');
    open.value = false;
    emit('changed', data);
  } catch (error) {
    impact.value = null;
    fail(error);
  } finally {
    busy.value = false;
  }
}

onUnmounted(() => { disposed = true; });
</script>

<style scoped lang="less">
.line { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin: 8px 0; }
.end { justify-content: flex-end; }
.grow { flex: 1; }
.impact { background: #f7f8fa; padding: 12px 16px; margin-top: 8px; }
.impact p { margin: 8px 0; }
</style>
