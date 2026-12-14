<!--
  * 底部版权信息（Haoz Work）
-->
<template>
  <div class="version">
    <span>©{{ currentYear }} Haoz Work · Enterprise AI Control Plane</span>
  </div>
</template>
<script setup lang="ts">
  import dayjs from 'dayjs';

  const currentYear = dayjs().year();
</script>

<style lang="less" scoped>
  .version {
    font-size: 12px;
    color: var(--hw-text-muted);
  }
</style>
