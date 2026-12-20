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
    <template v-else-if="!conflict">
      <div class="line">
        <span v-if="access">已应用成员 <b>{{ access.appliedMembers }} / {{ access.targetMembers }}</b>　已应用登录终端 <b>{{ access.appliedSessions }} / {{ access.targetSessions }}</b></span>
        <span v-else>{{ loading ? '正在核对回执…' : '回执加载失败' }}</span>
        <a-button type="link" :loading="loading" @click="loadAccess(page)">刷新回执</a-button>
      </div>
      <template v-if="access">
        <div class="row headings"><span>成员</span><span>授权来源</span><span>服务端</span><span>终端确认</span><span>操作</span></div>
        <article v-for="person in access.items" :key="person.memberId">
          <div class="row">
            <span><strong>{{ person.displayName }}</strong><small>{{ roles[person.role] }} · {{ person.memberId.slice(-6) }}</small></span>
            <span>{{ person.sources.map(sourceLabel).join(' + ') || '无授权' }}</span>
            <span><a-tag :color="person.authorized ? 'green' : 'default'">{{ person.authorized ? '允许读取' : '服务端已拒绝' }}</a-tag></span>
            <span>{{ receiptState(person.authorized, person.state) }}</span>
            <button class="link" :aria-expanded="expanded === person.memberId" @click="expanded = expanded === person.memberId ? '' : person.memberId">
              {{ expanded === person.memberId ? '收起回执' : '查看回执' }}
            </button>
          </div>
          <div v-if="expanded === person.memberId" class="terminals">
            <span v-if="!person.terminals.length">暂无有效登录终端</span>
            <div v-for="t in person.terminals" :key="t.number" class="line">
              <strong>登录终端 {{ t.number }}</strong>
              <span>{{ receiptState(person.authorized, t.state) }}</span>
              <span>客户端 {{ t.clientVersion || '未知' }}</span>
              <span v-if="t.confirmed && person.authorized">已应用 v{{ kb.revision }}</span>
              <span>最近活跃 {{ time(t.lastSeenAt) }}</span>
              <span>上次回执 {{ time(t.confirmedAt) }}</span>
              <span v-if="t.reasonCode">{{ reasons[t.reasonCode] || '请重新同步' }}</span>
            </div>
            <small v-if="!person.authorized">回执仅确认清单更新，不代表离线副本已物理清除。</small>
          </div>
        </article>
        <a-empty v-if="!access.items.length" description="没有有效成员" />
        <a-pagination v-if="access.total > size" :current="page" :total="access.total" :page-size="size"
          :show-size-changer="false" size="small" @change="loadAccess" />
      </template>
    </template>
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
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';

type Kb = { id: string; name: string; status: string; revision: string; visibility: string; roles: string[]; userIds?: string[] };
type Terminal = { number: number; state: string; clientVersion?: string; confirmed: boolean; reasonCode?: string; lastSeenAt: string; confirmedAt?: string };
type Member = { memberId: string; displayName: string; role: string; authorized: boolean; state: string; sources: string[]; terminals: Terminal[] };
type Access = { revision: string; total: number; appliedMembers: number; targetMembers: number; appliedSessions: number; targetSessions: number; items: Member[] };
type Impact = { total: number; added: number; removed: number; retainedByOtherSource: number };
const props = defineProps<{ orgId: string; kb: Kb; directory: boolean }>();
const emit = defineEmits<{ changed: [kb: Kb]; reload: [] }>();
const roles: Record<string, string> = { owner: '所有者', admin: '管理员', member: '普通成员' };
const roleOptions = Object.entries(roles).map(([value, label]) => ({ value, label }));
const states: Record<string, string> = {
  applied: '已应用', pending: '待同步', not_logged_in: '未登录', offline: '离线未确认', failed: '同步失败', incompatible: '版本不兼容',
};
const reasons: Record<string, string> = {
  unsupported_contract: '需要升级客户端', invalid_snapshot: '清单校验失败', apply_failed: '应用失败', sync_failed: '同步失败',
};
const size = 20;
const page = ref(1);
const expanded = ref('');
const access = ref<Access | null>(null);
const loading = ref(false);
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

/** 同一成员可以同时命中个人和角色。 */
function sourceLabel(source: string) {
  if (source === 'user') return '指定成员';
  if (source === 'all_members') return '全员';
  return '角色：' + (roles[source.slice(5)] || '未知');
}

/** 拒绝后的回执不再表示可读。 */
function receiptState(authorized: boolean, state: string) {
  if (!authorized && state === 'applied') return '清单更新已确认';
  return states[state] || '未确认';
}

/** 将服务端时间转换为本地时间。 */
function time(value?: string) {
  return value ? new Date(value).toLocaleString() : '暂无';
}

/** 版本冲突只能重新读取，不能自动覆盖。 */
function fail(error: any) {
  if (error?.data?.code === 30901) {
    conflict.value = true;
    open.value = false;
    access.value = null;
  } else {
    problem.value = '操作未完成，请重新核对权限和当前版本。';
  }
}

/** 先比较回执对应的库版本，避免把两个版本混在一起。 */
async function loadAccess(nextPage: number) {
  if (!props.directory || loading.value) return;
  loading.value = true;
  expanded.value = '';
  access.value = null;
  try {
    const { data } = await api.effectiveKbAccess(props.orgId, props.kb.id, nextPage, size);
    if (data.revision !== props.kb.revision) conflict.value = true;
    else {
      page.value = nextPage;
      access.value = data;
    }
  } catch (error) {
    fail(error);
  } finally {
    loading.value = false;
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
    members.value = data.filter((member) => member.status === 'active').map((member) => ({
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

onMounted(() => loadAccess(1));
onUnmounted(() => { disposed = true; });
</script>

<style scoped lang="less">
.line { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin: 8px 0; }
.end { justify-content: flex-end; }
.grow { flex: 1; }
.row { display: grid; grid-template-columns: 1.2fr 1.6fr 1fr 1fr 80px; gap: 12px; padding: 12px; align-items: center; border-bottom: 1px solid #ececef; overflow-wrap: anywhere; }
.headings, .terminals, .impact { background: #f7f8fa; }
.terminals, .impact { padding: 12px 16px; margin-top: 8px; }
.impact p { margin: 8px 0; }
small { display: block; color: #656773; font-size: 12px; }
.link { border: 0; background: transparent; padding: 0; color: #155db8; text-align: left; cursor: pointer; }
@media (max-width: 960px) {
  .row { grid-template-columns: repeat(2, minmax(0, 1fr)); padding-inline: 0; }
  .headings { display: none; }
}
</style>
