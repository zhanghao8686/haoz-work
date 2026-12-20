<template>
  <a-drawer :open="!!target" title="查看原文" width="min(560px, 100vw)" @close="emit('close')">
    <a-spin v-if="loading" />
    <a-result v-else-if="error" status="warning" :title="error">
      <template #extra><a-button @click="load">重新核对</a-button></template>
    </a-result>
    <article v-else-if="source">
      <h3>{{ source.fileName }}</h3>
      <p>{{ source.sourceVersion }} · {{ source.locator }}</p>
      <h4 v-if="source.sectionTitle">{{ source.sectionTitle }}</h4>
      <div>{{ source.content }}</div>
    </article>
  </a-drawer>
</template>
<script setup lang="ts">
  import { ref, watch } from 'vue';
  import { openworkAdminApi as api } from '/@/api/business/openwork/openwork-admin-api';

  const props = defineProps<{ org: string; kb: string; target: { documentId: string; chunkId: string; sourceVersion: string } | null }>();
  const emit = defineEmits(['close']);
  const loading = ref(false);
  const error = ref('');
  const source = ref<any>(null);
  let request = 0;

  /** 关闭或切换来源时立即清除原文，丢弃迟到响应。 */
  async function load() {
    const id = ++request;
    const item = props.target;
    source.value = null;
    error.value = '';
    if (!item) return;
    loading.value = true;
    try {
      const { data } = await api.kbSource(props.org, props.kb, item.documentId, item.chunkId, item.sourceVersion);
      if (id !== request) return;
      if (data?.chunkId !== item.chunkId || data.sourceVersion !== item.sourceVersion || data.documentId !== item.documentId) {
        throw new Error();
      }
      source.value = data;
    } catch {
      if (id === request) error.value = '无法核对当前版本，请刷新文档';
    } finally {
      if (id === request) loading.value = false;
    }
  }
  watch(() => [props.org, props.kb, props.target], load, { immediate: true });
</script>
<style scoped>
  article {
    overflow-wrap: anywhere;
  }
  article p {
    color: #64676d;
    margin-bottom: 24px;
  }
  article div {
    white-space: pre-wrap;
    line-height: 1.9;
  }
</style>
