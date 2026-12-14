<!--
  * Haoz Work 专属几何品牌 Logo（节点 H · Gateway Hub）
-->
<template>
  <span class="haoz-logo-badge" :style="{ width: `${size}px`, height: `${size}px`, borderRadius: `${Math.round(size * 0.27)}px` }">
    <svg
      :width="Math.round(size * 0.62)"
      :height="Math.round(size * 0.62)"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2.3"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d="M5 4v16M19 4v16M5 12h14" />
      <circle cx="12" cy="12" r="2.3" fill="currentColor" />
    </svg>
  </span>
</template>

<script setup lang="ts">
  defineProps({
    size: {
      type: Number,
      default: 30,
    },
  });
</script>

<style lang="less" scoped>
  .haoz-logo-badge {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    background: var(--hw-accent, #18181b);
    color: #ffffff;
    flex-shrink: 0;
    box-shadow: 0 2px 6px rgba(0, 0, 0, 0.12);
    transition: background-color 0.2s ease, transform 0.2s ease;
  }
</style>
