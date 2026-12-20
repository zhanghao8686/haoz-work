<template>
  <section class="audit-log">
    <header>
      <h2>操作审计</h2>
      <a-select v-model:value="orgId" show-search option-filter-prop="label" placeholder="管理组织"
        :options="organizations" @change="reset" />
    </header>
    <form class="filters" @submit.prevent="load">
      <a-input v-model:value="query.turnId" allow-clear placeholder="运行号" aria-label="运行号" />
      <a-input v-model:value="query.target" allow-clear placeholder="对象编号或类型" aria-label="对象" />
      <a-input v-model:value="query.action" allow-clear placeholder="操作代码" aria-label="操作" />
      <a-select v-model:value="query.result" allow-clear placeholder="全部结果" aria-label="结果"
        :options="Object.entries(results).map(([value, label]) => ({ value, label }))" />
      <a-range-picker v-model:value="dates" value-format="YYYY-MM-DD" popup-class-name="audit-calendar" />
      <div class="actions">
        <a-button type="primary" html-type="submit" :disabled="!orgId" :loading="loading"><SearchOutlined />查询</a-button>
        <a-button @click="reset"><ReloadOutlined />重置</a-button>
      </div>
    </form>
    <a-alert v-if="error" type="error" show-icon :message="error">
      <template #action><a-button size="small" @click="orgId ? load() : init()">重试</a-button></template>
    </a-alert>
    <a-spin :spinning="loading">
      <div class="log-row headings"><span>编号 / 时间</span><span>操作人</span><span>操作</span><span>对象 / 运行号</span><span>结果</span><span /></div>
      <a-empty v-if="!logs.length && !loading && !error" :description="orgId ? '没有匹配的审计记录' : '暂无可审计组织'" />
      <div v-for="log in pageItems" :key="log.id" class="log-row">
        <span>#{{ log.id }}<small>{{ log.createTime }}</small></span>
        <span>{{ log.actorId }}</span>
        <span>{{ actionName(log.action) }}<small v-if="log.action !== actionName(log.action)">{{ log.action }}</small></span>
        <span>{{ log.targetType === 'kb_turn' ? '知识问答' : log.targetType }}<small>{{ log.targetId }}</small></span>
        <span><a-tag v-if="log.result" :color="['failed','cancelled','revoked','unknown'].includes(log.result) ? 'orange' : 'blue'">
          {{ label(log.result) }}
        </a-tag><template v-else>已记录</template></span>
        <a-button size="small" type="link" @click="inspect(log)">详情<RightOutlined /></a-button>
      </div>
      <footer v-if="logs.length">
        <span>最近 {{ logs.length }} 条</span>
        <a-pagination v-model:current="page" simple :page-size="20" :total="logs.length" />
      </footer>
    </a-spin>
    <a-drawer :open="!!selected" title="处理详情" width="min(480px, 100vw)" @close="close">
      <div v-if="selected" class="audit-detail">
        <b>{{ actionName(selected.action) }}</b>
        <small>{{ selected.createTime }} · {{ selected.actorId }}</small>
        <p>{{ selected.targetType === 'kb_turn' ? '运行号' : '对象编号' }}：{{ selected.targetId }}</p>
        <template v-if="selected.targetType !== 'kb_turn'">
          <p v-for="(value, key) in selected.summary" :key="key">{{ key }}：{{ value }}</p>
        </template>
        <a-spin v-else-if="opening" />
        <a-alert v-else-if="!detail" message="记录已失效或暂不可用" type="warning">
          <template #action><a-button size="small" @click="inspect(selected)">重试</a-button></template>
        </a-alert>
        <template v-else>
          <p>受理请求号：{{ detail.requestId }}</p>
          <a-tag v-if="detail.revoked" color="orange">已撤回</a-tag>
          <a-tag>{{ label(detail.outcome || detail.state) }}</a-tag>
          <span v-if="detail.reason">{{ label(detail.reason) }}</span>
          <h3>授权与版本</h3>
          <div v-for="item in detail.grants" :key="item.id">
            知识库 #{{ item.id }} · 修订 {{ item.revision }} · {{ item.sources.map(label).join('、') }}
            <p>{{ item.versions.join('、') || '无已引用版本' }}</p>
          </div>
          <h3>处理过程</h3>
          <p v-for="step in detail.steps" :key="step.action">{{ step.time }} · {{ actionName(step.action) }}</p>
          <template v-if="detail.attempts">
            <h3>模型调用</h3>
            <p v-if="!detail.attempts.length">未调用模型</p>
            <div v-for="attempt in detail.attempts" :key="attempt.requestId">
              <b>{{ attempt.model }} · {{ label(attempt.usagePurpose) }}</b>
              <p>单次请求号：{{ attempt.requestId }}</p>
              <p>{{ label(attempt.attemptState) }} · {{ label(attempt.costState) }}</p>
            </div>
          </template>
        </template>
      </div>
    </a-drawer>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { ReloadOutlined, RightOutlined, SearchOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';

const results: Record<string,string> = {
  answered:'已回答', no_evidence:'未找到依据', conflict:'依据冲突', retrieval_only:'仅检索结果', failed:'失败',
  cancelled:'已停止', revoked:'已撤回', unknown:'待核实', accepted:'已受理', retrieving:'检索中', generating:'生成中', checking:'核验中', purged:'已清除',
};
const names: Record<string,string> = {
  ...results, completed:'已完成', deleted:'已清除', running:'处理中', user:'个人指定', all_members:'全员',
  'role:member':'成员角色','role:admin':'管理员角色','role:owner':'所有者角色', access_revoked:'权限已撤回',
  settled:'已结算', reserved:'已预留', released:'已释放', unpriced:'未定价', unmetered:'待计量', priced:'已计价',
  estimated:'费用估算', verified:'费用已核实', confirmed:'已确认', busy:'请求繁忙',
  answer:'回答', query_embed:'查询向量化', rerank:'重排', timeout:'超时', quota_exceeded:'额度不足', save_failed:'保存失败',
  source_changed:'资料变化', request_failed:'请求失败', upstream_unavailable:'上游不可用', disconnected:'连接断开',
};
const label = (value: string) => names[value] || value;
const actionName = (action: string) => action.startsWith('kb.turn.') ? `问答 · ${label(action.slice(8))}` : action;
const orgId = ref<string>();
const organizations = ref<{label:string; value:string}[]>([]);
const query = ref<Record<string,string>>({});
const dates = ref<string[]>();
const logs = ref<any[]>([]);
const selected = ref<any>();
const detail = ref<any>();
const page = ref(1);
const pageItems = computed(() => logs.value.slice((page.value-1)*20, page.value*20));
const loading = ref(false);
const opening = ref(false);
const error = ref('');
let generation = 0;
let selection = 0;

/** 更换条件时立即清空旧明细和未完成查询。 */
function close() {
  selection++;
  selected.value = detail.value = undefined;
  opening.value = false;
}
function invalidate() {
  close();
  generation++;
  page.value = 1;
  logs.value = [];
  loading.value = false;
  error.value = '';
}
watch([dates, query], invalidate, {deep:true, flush:'sync'});
function reset() {
  query.value = {};
  dates.value = undefined;
  void load();
}
/** 权限变更或切换组织后不接纳上一次接口结果。 */
async function inspect(log: any) {
  close();
  selected.value = log;
  if (!orgId.value || log.targetType !== 'kb_turn') return;
  const current = selection;
  opening.value = true;
  try {
    const {data} = await api.inspectTurn(orgId.value, log.targetId);
    if (current === selection && data?.turnId === log.targetId) detail.value = data;
  } catch {
    if (current === selection) detail.value = undefined;
  } finally {
    if (current === selection) opening.value = false;
  }
}
async function load() {
  invalidate();
  if (!orgId.value) return;
  const current = generation;
  loading.value = true;
  try {
    const filters = {...query.value};
    if (dates.value?.length === 2) [filters.from, filters.to] = dates.value;
    const {data} = await api.listAuditLogs(orgId.value, 200, filters);
    if (current !== generation) return;
    logs.value = data.map((row:any) => {
      const summary = JSON.parse(row.summaryJson || '{}');
      return {...row, summary, result:summary.result};
    });
  } catch {
    if (current === generation) error.value = '无法读取审计记录，请检查权限或网络';
  } finally {
    if (current === generation) loading.value = false;
  }
}
async function init() {
  try {
    const {data} = await api.auditContext();
    organizations.value = data.map((org:any) => ({value:org.id,label:`${org.name} (${org.slug})`}));
    orgId.value = organizations.value[0]?.value;
    await load();
  } catch {
    error.value = '无法加载可审计组织';
  }
}
onMounted(init);
</script>

<style scoped>
.audit-log{background:white;padding:18px;min-width:0;color:#232938}
header,footer,.actions{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
header,footer{justify-content:space-between}
header :deep(.ant-select){width:min(100%,300px)}
h2{font-size:18px;margin:0}
h3{margin:22px 0 8px;font-size:15px}
.filters{display:grid;grid-template-columns:minmax(200px,2fr) repeat(3,minmax(116px,1fr));gap:10px;margin:18px 0}
.filters :deep(.ant-picker){grid-column:span 2;min-width:0}
.log-row{display:grid;grid-template-columns:1fr 1fr 1.2fr 1.4fr .8fr 65px;align-items:center;gap:12px;padding:12px;border-bottom:1px solid #edf0f3;font-size:13px}
.log-row>span,.audit-detail{overflow-wrap:anywhere;min-width:0}
.log-row small,.audit-detail small{display:block;color:#647084;font-size:12px;margin-top:4px}
.audit-detail p{margin:6px 0}
.headings{background:#f7f8fa;font-weight:500}
footer{margin-top:14px}
@media(max-width:1024px){.filters{grid-template-columns:repeat(2,minmax(0,1fr))}.log-row{grid-template-columns:1fr 1fr 1fr}.headings{display:none}}
@media(max-width:640px){.audit-log{padding:12px}.filters,.log-row{grid-template-columns:1fr}.filters :deep(.ant-picker){grid-column:auto}.log-row{padding:12px 0;gap:6px;grid-template-columns:minmax(0,1fr) auto}.log-row>span:nth-child(-n+4){grid-column:1/-1}.actions{gap:6px}}
</style>
<style>
@media(max-width:640px){.audit-calendar .ant-picker-panels{flex-direction:column;max-height:60vh;overflow-y:auto}.audit-calendar .ant-picker-panel-container{max-width:100vw}}
</style>
