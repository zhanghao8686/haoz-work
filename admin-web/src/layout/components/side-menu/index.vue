<!--
  * 侧边栏菜单容器（Haoz Work 品牌 Logo + 递归菜单）
-->
<template>
  <div class="logo" @click="onGoHome" :style="{ width: `${sideMenuWidth}px` }" v-if="!collapsed">
    <HaozLogo :size="30" />
    <div class="brand-meta">
      <div class="title">{{ websiteName }}</div>
      <div class="subtitle">Enterprise Control Plane</div>
    </div>
  </div>
  <div class="min-logo" @click="onGoHome" v-if="collapsed">
    <HaozLogo :size="30" />
  </div>

  <div class="menu">
    <RecursionMenu :collapsed="collapsed" ref="menuRef" />
  </div>
</template>

<script setup lang="ts">
  import { computed, nextTick, ref, watch } from 'vue';
  import { useRouter } from 'vue-router';
  import RecursionMenu from './recursion-menu.vue';
  import HaozLogo from '/@/components/framework/haoz-logo/index.vue';
  import { HOME_PAGE_NAME } from '/@/constants/system/home-const';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';

  const appConfigStore = useAppConfigStore();
  const websiteName = computed(() => appConfigStore.websiteName || 'Haoz Work');
  const sideMenuWidth = computed(() => appConfigStore.sideMenuWidth || 224);

  const props = defineProps({
    collapsed: {
      type: Boolean,
      required: false,
      default: false,
    },
  });

  const menuRef = ref();

  watch(
    () => props.collapsed,
    (newValue) => {
      if (!newValue) {
        nextTick(() => menuRef.value?.updateOpenKeysAndSelectKeys());
      }
    }
  );

  const router = useRouter();
  function onGoHome() {
    router.push({ name: HOME_PAGE_NAME });
  }
</script>

<style lang="less" scoped>
  .side-menu {
    min-height: 100vh;
    overflow-y: auto;
    z-index: 10;

    .min-logo {
      height: 56px;
      padding: 0 12px;
      background-color: var(--hw-bg-sidebar);
      border-bottom: 1px solid var(--hw-border);
      position: fixed;
      width: 80px;
      z-index: 21;
      display: flex;
      justify-content: center;
      align-items: center;
      cursor: pointer;
    }

    .logo {
      height: 56px;
      background-color: var(--hw-bg-sidebar);
      border-bottom: 1px solid var(--hw-border);
      padding: 0 16px;
      position: fixed;
      z-index: 21;
      display: flex;
      cursor: pointer;
      justify-content: flex-start;
      align-items: center;
      gap: 10px;
      transition: background-color 0.2s ease, border-color 0.2s ease;

      .brand-meta {
        display: flex;
        flex-direction: column;
        line-height: 1.2;
        min-width: 0;
      }

      .title {
        font-size: 14px;
        font-weight: 700;
        letter-spacing: -0.02em;
        color: var(--hw-text-primary);
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
      }

      .subtitle {
        font-size: 10px;
        color: var(--hw-text-muted);
        white-space: nowrap;
        overflow: hidden;
        text-overflow: ellipsis;
        margin-top: 2px;
      }
    }
  }

  .menu {
    margin-top: 56px;
  }
</style>
