<template>
  <a-drawer open :title="title" :width="action === 'receipts' ? 'min(900px, 100vw)' : 'min(580px, 100vw)'"
    :closable="!busy" :mask-closable="!busy" :keyboard="!busy" @close="close">
    <a-alert v-if="conflict" type="warning" show-icon message="资源已被修改。请关闭并刷新列表，核对最新内容后再提交。" />
    <ResourceReceipts v-else-if="action === 'receipts' && item" :kind="item.resourceType" :id="item.id"
      :org-id="orgId" :revision="item.revision" @conflict="conflict = true" />
    <a-spin v-else-if="!ready && busy" />
    <template v-else-if="ready">
      <a-form v-show="!review" layout="vertical" :disabled="busy">
        <ResourceFields v-if="action === 'edit'" ref="fields" v-model="draft" v-model:busy="busy" v-model:issue="issue" :org-id="orgId" />
        <template v-if="managed && (action === 'edit' || action === 'setAccess')">
          <a-form-item label="使用范围">
            <a-radio-group v-model:value="draft.access.mode">
              <a-radio value="restricted">指定权限</a-radio>
              <a-radio value="all_members">全员可用</a-radio>
            </a-radio-group>
          </a-form-item>
          <template v-if="draft.access.mode === 'restricted'">
            <a-form-item label="按组织角色">
              <a-checkbox-group v-model:value="draft.access.roles" :options="roleOptions" />
            </a-form-item>
            <a-form-item v-if="directory" label="按指定成员" help="可同时按角色和成员授权。留空且不选角色时，无人可用。">
              <a-select mode="multiple" v-model:value="draft.access.userIds" :options="members" show-search
                option-filter-prop="label" placeholder="搜索成员姓名或邮箱" allow-clear />
            </a-form-item>
            <a-alert v-else type="info" message="没有目录权限，已指定的成员将保持不变。" />
          </template>
        </template>
        <a-form-item v-if="action === 'edit'" label="启用状态">
          <a-switch v-model:checked="draft.enabled" aria-label="启用资源" />
          {{ draft.enabled ? '已启用' : '已停用' }}
        </a-form-item>
      </a-form>
      <section v-if="review" class="review">
        <p><strong>{{ draft.name }}</strong> · {{ draft.version }} · {{ targetEnabled ? '启用' : '停用' }}</p>
        <p v-if="item">当前修订 {{ draft.revision }} · {{ item.scopeSummary }}</p>
        <template v-if="action === 'edit'">
          <p v-if="changes.length">变更项 {{ changes.join('、') }}</p>
          <template v-if="beforeText && beforeText !== afterText">
            <h4>当前正文</h4>
            <pre>{{ beforeText }}</pre>
          </template>
          <h4>{{ draft.resourceType === 'skill' ? '技能步骤' : draft.kind === 'instruction' ? '指令正文' : '模板样例预览' }}</h4>
          <pre>{{ review.content }}</pre>
        </template>
        <template v-if="draft.resourceType === 'prompt' && draft.kind === 'instruction'">
          <h4>同范围其他指令</h4>
          <p v-if="!review.impact.overlappingInstructions?.length">暂无重叠指令</p>
          <p v-for="(rule, i) in review.impact.overlappingInstructions" :key="i">{{ rule.priority }} · {{ rule.name }} · {{ rule.version }}</p>
        </template>
        <h4>授权影响</h4>
        <p>变更后范围内 {{ review.impact.total }} 人</p>
        <p>新增 {{ review.impact.added }} 人 · 失去访问 {{ review.impact.removed }} 人</p>
        <p>仍有其他授权来源 {{ review.impact.retainedByOtherSource }} 人</p>
        <a-alert v-if="zero" type="warning" show-icon
          :message="canWithdraw ? '确认撤至无人后，员工将无法再使用这项资源。' : '当前无人可用。请指定授权范围后再启用。'" />
        <a-alert v-else-if="!targetEnabled" type="info" show-icon message="停用时不向员工下发，授权范围仍会保留。" />
      </section>
    </template>
    <template #footer>
      <a-alert v-if="issue" :message="issue" type="error" show-icon class="issue" />
      <div class="line">
        <a-button :disabled="busy" @click="close">{{ conflict ? '关闭并刷新' : action === 'receipts' ? '关闭' : '取消' }}</a-button>
        <template v-if="ready && !conflict">
          <a-button v-if="review && (action === 'edit' || action === 'setAccess')" :disabled="busy" @click="review = undefined; issue = ''">返回修改</a-button>
          <a-button v-if="managed && !review" type="primary" :loading="busy" @click="preview">预览影响</a-button>
          <a-button v-else type="primary" :loading="busy" :danger="canWithdraw || action === 'disable'"
            :disabled="zero && !canWithdraw" @click="save">{{ confirmText }}</a-button>
        </template>
      </div>
    </template>
  </a-drawer>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { message, Modal } from 'ant-design-vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';
import ResourceFields from './resource-fields.vue';
import ResourceReceipts from './resource-receipts.vue';
import { accessFor, createDraft, writeRequest, type Action, type Draft, type Resource, type ResourceType } from './resource-draft';

type Impact = {
  total: number; added: number; removed: number; retainedByOtherSource: number;
  overlappingInstructions?: { name: string; version: string; priority: number }[];
};
const props = defineProps<{ orgId: string; action: Action | 'receipts'; item?: Resource; initialType: string; directory: boolean }>();
const emit = defineEmits<{ close: [refresh: boolean] }>();
const titles = { edit: '编辑', setAccess: '授权', disable: '停用', enable: '启用', receipts: '回执' };
const title = props.item ? titles[props.action] + ' · ' + props.item.name : '新增受管资源';
const roleOptions = [{ label: '所有者', value: 'owner' }, { label: '管理员', value: 'admin' }, { label: '普通成员', value: 'member' }];
const initialType = ['skill', 'plugin', 'mcp'].includes(props.initialType) ? props.initialType as ResourceType : 'prompt';
const draft = ref(createDraft(undefined, initialType));
const fields = ref<InstanceType<typeof ResourceFields>>();
const members = ref<{ label: string; value: string }[]>([]);
const review = ref<{ content: string; impact: Impact; request: Record<string, unknown> }>();
const ready = ref(false);
const busy = ref(false);
const conflict = ref(false);
const issue = ref('');
const managed = computed(() => draft.value.resourceType === 'prompt' || draft.value.resourceType === 'skill');
const targetEnabled = computed(() => props.action === 'enable' || (props.action !== 'disable' && draft.value.enabled));
const zero = computed(() => targetEnabled.value && review.value?.impact.total === 0);
const canWithdraw = computed(() => !!props.item?.enabled && zero.value);
const confirmText = computed(() => canWithdraw.value ? '确认撤至无人' : props.action === 'enable' || props.action === 'disable'
  ? '确认' + titles[props.action] : '确认保存');
let baseline: Draft;
const beforeText = computed(() => baseline.rawMarkdown || baseline.content);
const afterText = computed(() => draft.value.rawMarkdown || draft.value.content);
const changes = computed(() => {
  if (!props.item) return [];
  const captions = { name: '名称', version: '版本', kind: '用途类型', description: '说明', content: '正文',
    rawMarkdown: '技能内容', priority: '生效顺序', variables: '变量', example: '示例', access: '授权', enabled: '状态' };
  return (Object.keys(captions) as (keyof typeof captions)[])
    .filter((key) => JSON.stringify(baseline[key]) !== JSON.stringify(draft.value[key]))
    .map((key) => captions[key]);
});

/** 冲突时不重放写请求，其他失败保留输入供修正。 */
function fail(error: unknown) {
  const response = (error as { data?: { code?: number; msg?: string } }).data;
  if (response?.code === 30902 && !props.item) issue.value = '唯一标识已被占用，请更换后重试。';
  else if (response?.code === 30902) conflict.value = true;
  else issue.value = response?.msg || (error instanceof Error ? error.message : '操作未完成，请核对权限和资源版本。');
}

/** 详情与目录都加载成功后才允许提交，不能以空表单覆盖受限原件。 */
async function initialize() {
  if (props.action === 'receipts') return;
  busy.value = true;
  try {
    if (props.item) {
      const { data } = await api.resourceDetail(props.orgId, props.item.id);
      if (data.revision !== props.item.revision || data.legacyState === 'pending_review') {
        conflict.value = true;
        return;
      }
      draft.value = createDraft(data);
      if (managed.value && (!data.access || (props.directory && !Array.isArray(data.access.userIds)))) {
        throw new Error('无法确认原授权范围，请核对权限。');
      }
    } else if (props.initialType === 'instruction') draft.value.kind = 'instruction';
    if (props.directory && (props.action === 'setAccess' || (props.action === 'edit' && (!props.item || managed.value)))) {
      const { data } = await api.listMembers(props.orgId);
      members.value = data.filter((m: { status: string }) => m.status === 'active')
        .map((m: { displayName: string; email: string; userId: string }) => ({ label: m.displayName + ' (' + m.email + ')', value: m.userId }));
    }
    baseline = JSON.parse(JSON.stringify(draft.value));
    ready.value = true;
  } catch (error) {
    fail(error);
  } finally {
    busy.value = false;
  }
  if (ready.value && (props.action === 'enable' || props.action === 'disable')) await preview();
}

/** 在同一次预览中冻结提交内容和有效范围，返回修改后必须再预览。 */
async function preview() {
  if (busy.value || props.action === 'receipts') return;
  busy.value = true;
  issue.value = '';
  try {
    const content = props.action === 'edit' && fields.value ? await fields.value.preview() : '';
    const form = draft.value;
    const request = writeRequest(form, props.action, props.directory);
    const { data } = await api.previewResource(props.orgId, {
      mode: 'access', kind: form.resourceType, id: form.id, expectedRevision: form.revision,
      enabled: targetEnabled.value, access: accessFor(form, props.directory),
    });
    if (![data.total, data.added, data.removed, data.retainedByOtherSource].every(Number.isInteger)) {
      throw new Error('授权预览信息不完整，请重新加载。');
    }
    review.value = { content, request, impact: data };
  } catch (error) {
    fail(error);
  } finally {
    busy.value = false;
  }
}

/** 首次启用不允许空集，已启用资源撤到零人须由确认按钮显式提交。 */
async function save() {
  if (busy.value || conflict.value || (zero.value && !canWithdraw.value)) return;
  busy.value = true;
  issue.value = '';
  try {
    const request = managed.value ? review.value?.request : writeRequest(draft.value, 'edit', props.directory);
    if (!request) return;
    await api.upsertResource(props.orgId, canWithdraw.value ? { ...request, confirmEmpty: true } : request);
    message.success(managed.value ? '已保存，终端应用情况请查看回执' : '已保存');
    emit('close', true);
  } catch (error) {
    if (props.action === 'edit' || props.action === 'setAccess') review.value = undefined;
    fail(error);
  } finally {
    busy.value = false;
  }
}

/** 取消未提交的改动前确认，避免误按 Esc 丢失草稿。 */
function close() {
  if (busy.value) return;
  if (ready.value && !conflict.value && JSON.stringify(draft.value) !== JSON.stringify(baseline)) {
    Modal.confirm({ title: '放弃未保存的修改？', okText: '放弃修改', cancelText: '继续编辑', onOk: () => emit('close', false) });
  } else emit('close', conflict.value);
}

onMounted(initialize);
</script>

<style scoped lang="less">
.line { display: flex; gap: 8px; align-items: center; justify-content: flex-end; flex-wrap: wrap; }
.issue { margin: 4px 0 12px; overflow-wrap: anywhere; }
.review { overflow-wrap: anywhere; }
.review pre { margin: 8px 0 20px; padding: 12px; background: #f7f8fa; white-space: pre-wrap; font-family: inherit; }
.review h4 { font-size: 14px; font-weight: 600; }
</style>
