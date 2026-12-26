<template>
  <section class="resource-page">
    <header class="line">
      <h1>受管资源中心</h1>
      <a-select v-model:value="orgId" class="org-picker" show-search option-filter-prop="label" placeholder="选择组织"
        :options="organizations" @change="reset" />
      <a-button :loading="loading" @click="refresh">刷新</a-button>
      <a-button v-if="rights.manage" type="primary" :disabled="!orgId" @click="open('edit')">
        <template #icon><PlusOutlined /></template>新增受管资源
      </a-button>
    </header>
    <a-alert v-if="problem" show-icon type="error" :message="problem" />
    <section v-else class="panel">
      <div class="line filters">
        <a-input-search v-model:value="keyword" placeholder="搜索名称或资源标识" allow-clear @search="search" />
        <a-select v-model:value="filter" aria-label="资源类型" :options="typeOptions" @change="search" />
        <a-select v-model:value="status" aria-label="资源状态" :options="statusOptions" @change="search" />
        <a-button type="link" @click="reset">清除筛选</a-button>
      </div>
      <a-spin :spinning="loading">
        <div class="resource-row headings">
          <span>资源名称</span><span>类型</span><span>版本</span><span>使用范围</span><span>状态</span>
          <span v-if="rights.manage">操作</span>
        </div>
        <article v-for="row in rows" :key="row.id" class="resource-row">
          <span class="name"><strong>{{ row.name }}</strong><small>{{ row.resourceKey }}</small></span>
          <span>{{ row.kind === 'prompt' ? '提示词' : typeNames[row.kind || row.resourceType] || typeNames[row.resourceType] }}</span>
          <span>{{ row.version }}<small v-if="row.revision">修订 {{ row.revision }}</small></span>
          <span>{{ row.scopeSummary || '—' }}<small v-if="row.hasSecret">凭据已托管</small></span>
          <span>
            <a-tag v-if="row.legacyState === 'pending_review'" color="orange">待核准</a-tag>
            <a-tag v-else :color="row.enabled ? 'green' : 'default'">{{ row.enabled ? '已启用' : '已停用' }}</a-tag>
          </span>
          <div v-if="rights.manage" class="line actions">
            <span v-if="row.legacyState === 'pending_review'">请核对旧配置后用新标识创建</span>
            <template v-else>
              <a-button type="link" size="small" @click="open('edit', row)">编辑</a-button>
              <template v-if="row.resourceType === 'prompt' || row.resourceType === 'skill'">
                <a-button type="link" size="small" @click="open('setAccess', row)">授权</a-button>
                <a-button v-if="rights.directory" type="link" size="small" @click="open('receipts', row)">回执</a-button>
                <a-button type="link" size="small" :danger="row.enabled" @click="open(row.enabled ? 'disable' : 'enable', row)">
                  {{ row.enabled ? '停用' : '启用' }}
                </a-button>
              </template>
            </template>
          </div>
        </article>
        <a-empty v-if="!rows.length && !loading" :description="orgId ? '没有匹配的资源' : '暂无可管理的组织'" />
      </a-spin>
      <div class="line pagination">
        <span>共 {{ total }} 条资源</span>
        <a-pagination v-if="total > pageSize" size="small" :total="total" :page-size="pageSize"
          :current="page" :show-size-changer="false" @change="load" />
      </div>
    </section>
    <ResourceEditor v-if="editor && orgId" :org-id="orgId" :directory="rights.directory" :action="editor.action"
      :item="editor.row" :initial-type="filter" @close="closeEditor" />
  </section>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref } from 'vue';
import { PlusOutlined } from '@ant-design/icons-vue';
import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';
import type { Action, Resource } from './resource-draft';
import ResourceEditor from './resource-editor.vue';

const typeNames: Record<string, string> = {
  template: '员工模板', instruction: '企业指令', skill: '无脚本技能', prompt: '全部提示词', plugin: '插件', mcp: 'MCP 连接',
};
const typeOptions = [{ value: '', label: '全部类型' }, ...Object.entries(typeNames).map(([value, label]) => ({ value, label }))];
const statusOptions = [{ value: 'all', label: '全部状态' }, { value: 'enabled', label: '已启用' }, { value: 'disabled', label: '已停用' }];
const rights = reactive({ manage: false, directory: false });
const organizations = ref<{ value: string; label: string }[]>([]);
const orgId = ref<string>();
const filter = ref('');
const status = ref('all');
const keyword = ref('');
const pageSize = 15;
const page = ref(1);
const total = ref(0);
const rows = ref<Resource[]>([]);
const loading = ref(false);
const problem = ref('');
type Mode = Action | 'receipts';
const editor = ref<{ action: Mode; row?: Resource }>();
let generation = 0;

/** 组织和可执行操作来自资源管理权限，不依赖通用成员目录。 */
async function refresh() {
  const current = ++generation;
  loading.value = true;
  problem.value = '';
  rows.value = [];
  total.value = 0;
  rights.manage = rights.directory = false;
  try {
    const { data } = await api.resourceContext();
    if (generation !== current) return;
    organizations.value = data.organizations.map((org: { id: string; name: string; slug: string }) =>
      ({ value: org.id, label: org.name + ' (' + org.slug + ')' }));
    rights.manage = data.manage === true;
    rights.directory = data.directory === true;
    if (!organizations.value.some((org) => org.value === orgId.value)) orgId.value = organizations.value[0]?.value;
    await load(1);
  } catch {
    if (current === generation) problem.value = '无法加载管理权限，请刷新后重试。';
  } finally {
    if (current === generation) loading.value = false;
  }
}

/** 快速切换组织或筛选条件时，旧响应不得覆盖新列表。 */
async function load(next: number) {
  if (!orgId.value) return;
  const current = ++generation;
  rows.value = [];
  total.value = 0;
  loading.value = true;
  problem.value = '';
  try {
    const { data } = await api.listResources(orgId.value, {
      resourceType: filter.value, status: status.value, keyword: keyword.value.trim(), pageNum: next, pageSize,
    });
    if (generation !== current) return;
    if (!Array.isArray(data.list)) throw new Error('管理列表格式不兼容');
    if (!data.list.length && next > 1) return load(next - 1);
    page.value = next;
    rows.value = data.list;
    total.value = data.total;
  } catch {
    if (current === generation) problem.value = '无法加载受管资源，请核对组织权限后刷新。';
  } finally {
    if (current === generation) loading.value = false;
  }
}

/** 检索条件变化后从第一页查看。 */
function search() {
  load(1);
}

/** 切换组织后不沿用旧组织的筛选和弹窗。 */
function reset() {
  editor.value = undefined;
  filter.value = keyword.value = '';
  status.value = 'all';
  search();
}

/** 弹窗仅传递摘要，按管理权限另取最新正文。 */
function open(action: Mode, row?: Resource) {
  if (orgId.value && rights.manage) editor.value = { action, row };
}

/** 变更后重新取列表，不把保存成功当作终端已应用。 */
function closeEditor(reload: boolean) {
  editor.value = undefined;
  if (reload) load(page.value);
}

onMounted(refresh);
onUnmounted(() => { generation++; });
</script>

<style scoped lang="less">
.resource-page { padding: 20px; color: #202127; }
.line { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
h1 { margin: 0 auto 0 0; font-size: 21px; font-weight: 600; }
.org-picker { width: min(240px, 100%); }
.panel { margin-top: 16px; padding: 16px 18px; background: #fff; border-radius: 10px; }
.filters { padding-bottom: 16px; }
.filters .ant-input-search { width: min(310px, 100%); }
.filters .ant-select { width: 130px; }
.resource-row { display: grid; align-items: center; grid-template-columns: 1.6fr 1fr 0.85fr 1.3fr 0.8fr 210px;
  gap: 10px; padding: 14px 10px; border-bottom: 1px solid #ededf1; overflow-wrap: anywhere; }
.headings { color: #606574; background: #f7f8fa; font-size: 13px; }
small { display: block; color: #686e7c; margin-top: 2px; font-size: 12px; }
.actions { gap: 2px; }
.pagination { justify-content: space-between; margin-top: 16px; color: #636875; }
@media (max-width: 1024px) {
  .headings { display: none; }
  article.resource-row { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .name, .actions { grid-column: 1 / -1; }
}
@media (max-width: 600px) {
  .resource-page, .panel { padding: 10px; }
  h1 { width: 100%; }
  .filters .ant-select { flex: 1; min-width: 108px; }
  article.resource-row { grid-template-columns: repeat(2, minmax(0, 1fr)); padding-inline: 0; }
}
</style>
