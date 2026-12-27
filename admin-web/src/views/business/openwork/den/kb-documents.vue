<template>
  <div class="documents">
    <div class="filters">
      <label
        >知识库
        <a-select
          class="doc-switch"
          :value="kb.id"
          :options="libraries.map((k) => ({ value: k.id, label: k.name }))"
          show-search
          option-filter-prop="label"
          @change="
            (id: number | string) =>
              emit(
                'library',
                libraries.find((k) => k.id === id)
              )
          "
        />
      </label>
      <a-input v-model:value="keyword" allow-clear placeholder="搜索文件名或文档编号" class="search">
        <template #prefix><SearchOutlined /></template>
      </a-input>
      <a-select v-model:value="status" :options="statuses" aria-label="筛选文档状态" class="filter" />
      <span>{{ audience }}</span>
    </div>
    <a-alert v-if="error" type="error" :message="error">
      <template #action><a-button size="small" @click="load()">重试</a-button></template>
    </a-alert>
    <a-spin v-else :spinning="loading">
      <div class="doc-table">
        <div class="doc-grid headings">
          <span>文档名称</span><span>版本</span><span>解析</span><span>分块</span><span>状态</span><span>操作</span>
        </div>
        <a-empty v-if="!visible.length && !loading" :description="items.length ? '没有匹配的文档' : '暂无文档'" />
        <div v-for="doc in visible" :key="doc.id" class="doc-grid document-row" :class="{ selected: selected?.id === doc.id }" @click="select(doc)">
          <div class="name">
            <FileTextOutlined class="icon" />
            <div>
              <button class="filename" :title="doc.fileName" @click.stop="select(doc)">{{ doc.fileName }}</button>
              <small
                >{{ doc.processMode === 'qa' ? '问答对' : '原文' }} · {{ doc.createUserName || '未记录' }} · {{ doc.createTime?.slice(0, 10) }}</small
              >
              <small v-if="doc.replacesDocumentId">{{ doc.status === 'ready' ? '已更新版本' : '版本替换' }}</small>
            </div>
          </div>
          <span class="version">{{ doc.sourceVersion }}</span>
          <div class="progress">
            <template v-if="doc.status === 'ready'"><CheckCircleOutlined class="check" /> 已完成</template>
            <template v-else>{{ labels[doc.status] || '待核实' }}</template>
            <a-progress
              v-if="pending(doc) && doc.totalChunks"
              :percent="Math.min(99, Math.round((doc.processedChunks * 100) / doc.totalChunks))"
              size="small"
            />
          </div>
          <span
            >{{ doc.chunkCount }} 段<small v-if="doc.vectorCount">向量 {{ doc.vectorCount }}</small></span
          >
          <div>
            <a-tag :color="published(doc) ? 'success' : pending(doc) ? 'processing' : 'default'">
              {{ published(doc) ? '已发布' : kb.status === 'archived' ? '已归档' : '未发布' }}
            </a-tag>
          </div>
          <div class="actions" @click.stop>
            <a-button v-if="doc.status === 'ready'" size="small" type="link" @click="select(doc)">查看分块</a-button>
            <a-button v-if="published(doc)" size="small" type="link" @click="emit('replace', doc)">更新版本</a-button>
            <a-button v-if="doc.status === 'failed' && kb.status === 'active'" size="small" type="link" @click="retry = doc">重试</a-button>
            <a-popconfirm
              v-if="!pending(doc) && kb.status === 'active'"
              title="删除文档将移除它的全部分块，确认继续？"
              ok-text="删除"
              cancel-text="取消"
              @confirm="emit('remove', doc)"
            >
              <a-button size="small" type="link" danger>删除</a-button>
            </a-popconfirm>
          </div>
          <div v-if="doc.errorMessage" class="reason">{{ doc.errorMessage }}</div>
        </div>
        <div class="count">
          共 {{ filtered.length }} 份文档
          <a-pagination v-if="filtered.length > 10" v-model:current="page" :total="filtered.length" :show-size-changer="false" simple />
        </div>
      </div>
    </a-spin>
    <section v-if="selected" class="doc-preview">
      <div class="preview-title">
        <h3>{{ selected.fileName }} · 分块预览</h3>
        <a-button type="link" :disabled="!verified" @click="show(verified)"><FileSearchOutlined />查看原文</a-button>
        <a-button v-if="published(selected)" size="small" @click="emit('manage', selected)">管理分块</a-button>
      </div>
      <small>{{ selected.sourceVersion }} · {{ selected.chunkCount }} 段 · {{ selected.createTime?.replace('T', ' ').slice(0, 16) }} UTC</small>
      <a-spin v-if="previewing" />
      <a-alert v-else-if="previewError" type="warning" message="分块加载失败，原件或版本可能已变更">
        <template #action><a-button size="small" @click="select(selected)">重新加载</a-button></template>
      </a-alert>
      <a-empty v-else-if="!chunks.length" description="暂无分块" />
      <button v-for="c in chunks.slice((chunkPage - 1) * 8, chunkPage * 8)" :key="c.id" class="chunk" :disabled="!c.locator" @click="show(c)">
        <span>{{ String(c.chunkIndex + 1).padStart(2, '0') }}</span>
        <div>
          <strong>{{ c.sectionTitle || c.question || c.locator || '分块' }}</strong>
          <small v-if="!c.locator">{{ c.enabled ? '无法核对原文' : '已停用' }}</small>
          <p>{{ c.content }}</p>
        </div>
        <ArrowUpOutlined v-if="c.locator" :rotate="45" />
      </button>
      <a-pagination v-if="chunks.length > 8" v-model:current="chunkPage" :total="chunks.length" :page-size="8" simple />
    </section>
    <KbDocumentSource :org="org" :kb="kb.id" :target="source" @close="source = null" />
    <a-modal
      :open="!!retry"
      title="重试解析"
      ok-text="确认重试"
      cancel-text="取消"
      :confirm-loading="retrying"
      :closable="!retrying"
      :mask-closable="false"
      @cancel="!retrying && (retry = null)"
      @ok="retryFailed"
    >
      <p>{{ retry?.fileName }} · {{ kb.name }}</p>
      <p v-if="retry?.replacesDocumentId">替换成功后旧版本的历史引用会失效，失败不影响原版本。</p>
      <p>将按原文件重新解析，模型调用可能产生费用。</p>
    </a-modal>
  </div>
</template>
<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { ArrowUpOutlined, CheckCircleOutlined, FileSearchOutlined, FileTextOutlined, SearchOutlined } from '@ant-design/icons-vue';
  import { message } from 'ant-design-vue';
  import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';
  import KbDocumentSource from './kb-document-source.vue';

  type Doc = {
    id: string;
    fileName: string;
    sourceVersion: string;
    status: string;
    processMode: string;
    replacesDocumentId?: string;
    createTime: string;
    createUserName: string;
    chunkCount: number;
    vectorCount: number;
    processedChunks: number;
    totalChunks: number;
    errorMessage?: string;
  };
  type Chunk = { id: string; chunkIndex: number; locator?: string; sectionTitle?: string; question?: string; content: string; enabled: boolean };
  const props = defineProps<{
    org: string;
    kb: { id: string; name: string; revision: string; status: string };
    libraries: { id: string; name: string }[];
    audience: string;
    refresh: number;
  }>();
  const emit = defineEmits(['library', 'replace', 'remove', 'manage', 'refresh']);
  const items = ref<Doc[]>([]);
  const chunks = ref<Chunk[]>([]);
  const selected = ref<Doc | null>(null);
  const retry = ref<Doc | null>(null);
  const source = ref<{ documentId: string; chunkId: string; sourceVersion: string } | null>(null);
  const loading = ref(false);
  const retrying = ref(false);
  const previewing = ref(false);
  const previewError = ref(false);
  const error = ref('');
  const page = ref(1);
  const chunkPage = ref(1);
  const keyword = ref('');
  const status = ref('all');
  const statuses = [
    { value: 'all', label: '全部状态' },
    { value: 'ready', label: '已完成' },
    { value: 'processing', label: '处理中' },
    { value: 'failed', label: '解析失败' },
    { value: 'unavailable', label: '待核验' },
  ];
  const labels: Record<string, string> = { queued: '排队中', parsing: '解析中', indexing: '入库中', failed: '解析失败', unavailable: '待核验' };
  const pending = (d: Doc) => ['queued', 'parsing', 'indexing'].includes(d.status);
  const published = (d: Doc) => props.kb.status === 'active' && d.status === 'ready';
  const filtered = computed(() =>
    items.value.filter(
      (d) =>
        (status.value === 'all' || d.status === status.value || (status.value === 'processing' && pending(d))) &&
        `${d.fileName} ${d.sourceVersion}`.toLowerCase().includes(keyword.value.trim().toLowerCase())
    )
  );
  const visible = computed(() => filtered.value.slice((page.value - 1) * 10, page.value * 10));
  const verified = computed(() => chunks.value.find((c) => c.locator));
  let timer: ReturnType<typeof setTimeout>;
  let request = 0;
  let selection = 0;

  /** 轮询只针对当前页签所在库，入库结束后同步更新父页的库修订。 */
  async function load(poll = false) {
    const id = ++request;
    clearTimeout(timer);
    error.value = '';
    loading.value = !poll;
    try {
      const { data } = await api.listKbDocuments(props.org, props.kb.id);
      if (request !== id) return;
      const previous = items.value.filter(pending);
      items.value = data;
      page.value = Math.min(page.value, Math.max(1, Math.ceil(filtered.value.length / 10)));
      if (previous.some((old) => !items.value.some((d) => d.id === old.id && pending(d)))) emit('refresh');
      if (items.value.some(pending)) timer = setTimeout(() => load(true), 1500);
    } catch {
      if (id !== request) return;
      items.value = [];
      error.value = '无法加载文档，请检查权限和连接';
    } finally {
      if (id === request) loading.value = false;
    }
  }

  /** 只从当前可见的已完成文档选择，未核验的分块不能打开原文。 */
  async function select(doc?: Doc) {
    if (doc && doc.status !== 'ready') return;
    const id = ++selection;
    selected.value = doc || null;
    source.value = null;
    chunks.value = [];
    previewError.value = false;
    chunkPage.value = 1;
    if (!doc) return;
    previewing.value = true;
    try {
      const { data } = await api.listKbChunks(props.org, props.kb.id, doc.id);
      if (id === selection) chunks.value = data;
    } catch {
      if (id === selection) previewError.value = true;
    } finally {
      if (id === selection) previewing.value = false;
    }
  }

  /** 传入不可变的版本和分块号，抽屉重新核对原件。 */
  function show(chunk?: Chunk) {
    if (!chunk?.locator || !selected.value) return;
    source.value = { documentId: selected.value.id, chunkId: chunk.id, sourceVersion: selected.value.sourceVersion };
  }

  /** 只确认入队，最终发布状态以轮询返回为准。 */
  async function retryFailed() {
    if (retrying.value || !retry.value) return;
    retrying.value = true;
    try {
      await api.retryKbDocument(props.org, props.kb.id, retry.value.id, props.kb.revision);
      retry.value = null;
      message.success('已重新入队');
      emit('refresh');
    } catch {
      retry.value = null;
      emit('refresh');
    } finally {
      retrying.value = false;
    }
  }
  watch([keyword, status], () => (page.value = 1));
  watch(visible, (rows) => {
    const current = rows.find((d) => d.id === selected.value?.id && d.status === 'ready');
    if (!current || (selected.value !== current && !items.value.some(pending))) select(current || rows.find((d) => d.status === 'ready'));
  });
  watch(
    () => props.refresh,
    () => load(),
    { immediate: true }
  );
  onBeforeUnmount(() => {
    clearTimeout(timer);
    request++;
    selection++;
  });
</script>
<style scoped lang="less">
  .documents {
    min-width: 0;
    overflow-wrap: anywhere;
  }
  .filters,
  .actions,
  .count,
  .preview-title {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
    align-items: center;
  }
  .filters {
    margin: 4px 0 16px;
  }
  .filters > span:last-child {
    color: #64676d;
    margin-left: auto;
    font-size: 13px;
  }
  .doc-switch {
    width: 180px;
    margin-left: 10px;
  }
  .search {
    width: 250px;
  }
  .filter {
    width: 116px;
  }
  .doc-table {
    border: 1px solid #e5e7eb;
    border-radius: 8px;
    background: white;
    overflow: hidden;
  }
  .doc-grid {
    display: grid;
    grid-template-columns: minmax(0, 1.9fr) minmax(0, 1fr) minmax(0, 0.84fr) minmax(0, 0.6fr) 72px 214px;
    gap: 10px;
    align-items: center;
    padding: 14px 16px;
    border-bottom: 1px solid #eceef1;
    font-size: 13px;
  }
  .headings {
    background: #f6f7f9;
    color: #4c515b;
  }
  .document-row.selected {
    background: #f3f7ff;
  }
  .name {
    display: grid;
    grid-template-columns: 30px minmax(0, 1fr);
    gap: 10px;
    align-items: center;
  }
  .icon {
    color: #2563eb;
    background: #e7efff;
    padding: 8px 0;
    border-radius: 6px;
    font-size: 16px;
  }
  button.filename,
  button.chunk {
    border: 0;
    text-align: left;
    padding: 0;
    cursor: pointer;
    background: none;
    color: inherit;
  }
  button.filename {
    font-weight: 600;
    width: 100%;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  small,
  .count {
    display: block;
    font-size: 12px;
    color: #686d78;
  }
  .count {
    display: flex;
    padding: 10px 16px;
    justify-content: space-between;
  }
  .actions {
    gap: 0;
  }
  .actions :deep(.ant-btn-link:not(.ant-btn-dangerous)) {
    color: #242931;
  }
  .check {
    color: #07835b;
  }
  .reason {
    grid-column: 1/-1;
    color: #b42318;
  }
  .doc-preview {
    margin-top: 26px;
  }
  .preview-title h3 {
    flex: 1;
    min-width: 150px;
    margin: 0;
    font-size: 16px;
    line-height: 1.6;
  }
  button.chunk {
    width: 100%;
    padding: 18px 8px;
    display: grid;
    grid-template-columns: 26px minmax(0, 1fr) 18px;
    gap: 10px;
    align-items: center;
    border-bottom: 1px solid #e5e7eb;
  }
  button.chunk:hover:enabled {
    background: #f4f7ff;
  }
  button.chunk:disabled {
    cursor: default;
  }
  .chunk span {
    color: #707784;
  }
  .chunk p {
    margin: 5px 0 0;
    color: #515967;
    display: -webkit-box;
    -webkit-line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
    white-space: pre-wrap;
  }
  @media (max-width: 1150px) {
    .doc-grid {
      grid-template-columns: minmax(0, 1.7fr) minmax(0, 1fr) 78px 60px 72px 130px;
    }
  }
  @media (max-width: 760px) {
    .headings {
      display: none;
    }
    .document-row {
      grid-template-columns: minmax(0, 1fr) auto auto;
      padding: 12px;
      gap: 8px;
    }
    .name,
    .version,
    .actions {
      grid-column: 1/-1;
    }
    .version {
      color: #687080;
    }
    .preview-title h3 {
      flex-basis: 100%;
    }
    .filters > span:last-child {
      margin-left: 0;
    }
    .filters,
    .preview-title {
      gap: 8px;
    }
    .doc-switch {
      width: min(200px, 60vw);
    }
    .search {
      width: 100%;
    }
    .actions :deep(button) {
      padding-inline: 4px;
    }
  }
</style>
