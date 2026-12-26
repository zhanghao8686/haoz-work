<template>
  <section>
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
            <span v-if="t.confirmed && person.authorized">已应用 v{{ revision }}</span>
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
  </section>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';

type Terminal = { number: number; state: string; clientVersion?: string; confirmed: boolean; reasonCode?: string; lastSeenAt: string; confirmedAt?: string };
type Member = { memberId: string; displayName: string; role: string; authorized: boolean; state: string; sources: string[]; terminals: Terminal[] };
type Access = { revision: string; total: number; appliedMembers: number; targetMembers: number; appliedSessions: number; targetSessions: number; items: Member[] };
const props = defineProps<{ orgId: string; kind: string; id: string; revision: string }>();
const emit = defineEmits<{ conflict: [] }>();
const roles: Record<string, string> = { owner: '所有者', admin: '管理员', member: '普通成员' };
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

/** 先比较回执对应的资源修订，避免把两个版本混在一起。 */
async function loadAccess(nextPage: number) {
  if (loading.value) return;
  loading.value = true;
  expanded.value = '';
  access.value = null;
  try {
    const { data } = await api.effectiveAccess(props.orgId, props.kind, props.id, nextPage, size);
    if (data.revision !== props.revision) emit('conflict');
    else {
      page.value = nextPage;
      access.value = data;
    }
  } catch {
    access.value = null;
  } finally {
    loading.value = false;
  }
}


onMounted(() => loadAccess(1));
</script>

<style scoped lang="less">
.line { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin: 8px 0; }
.row { display: grid; grid-template-columns: 1.2fr 1.6fr 1fr 1fr 80px; gap: 12px; padding: 12px; align-items: center; border-bottom: 1px solid #ececef; overflow-wrap: anywhere; }
.headings, .terminals { background: #f7f8fa; }
.terminals { padding: 12px 16px; margin-top: 8px; }
small { display: block; color: #656773; font-size: 12px; }
.link { border: 0; background: transparent; padding: 0; color: #155db8; text-align: left; cursor: pointer; }
@media (max-width: 960px) {
  .row { grid-template-columns: repeat(2, minmax(0, 1fr)); padding-inline: 0; }
  .headings { display: none; }
}
</style>
