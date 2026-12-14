<!--
  * 顶栏右侧操作区：一键主题切换 + 消息通知 + 高级设置 + 用户头像
-->
<template>
  <a-space :size="8" align="center" class="header-user-space">
    <HeaderThemeSwitcher />
    <div class="setting">
      <HeaderMessage ref="headerMessage" />
      <a-tooltip placement="bottom" title="高级布局设置">
        <a-button type="text" @click="showSetting" class="operate-icon">
          <template #icon><setting-outlined /></template>
        </a-button>
      </a-tooltip>
    </div>
    <div class="user-space-item">
      <HeaderAvatar />
    </div>
    <div class="user-space-item" @click="showHelpDoc" v-if="showHelpDocFlag">
      <span>帮助文档</span>
      <DoubleLeftOutlined v-if="!helpDocExpandFlag" />
    </div>

    <HeaderSetting ref="headerSetting" />
  </a-space>
</template>

<script setup lang="ts">
  import HeaderAvatar from './header-avatar.vue';
  import HeaderSetting from './header-setting.vue';
  import HeaderMessage from './header-message.vue';
  import HeaderThemeSwitcher from './header-theme-switcher.vue';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';
  import { computed, ref } from 'vue';
  import { theme } from 'ant-design-vue';

  const headerSetting = ref();
  function showSetting() {
    headerSetting.value.show();
  }

  function showHelpDoc() {
    useAppConfigStore().showHelpDoc();
  }

  const showHelpDocFlag = computed(() => useAppConfigStore().helpDocFlag);
  const helpDocExpandFlag = computed(() => useAppConfigStore().helpDocExpandFlag);

  const { useToken } = theme;
  const { token } = useToken();
</script>

<style lang="less" scoped>
  .header-user-space {
    height: 100%;
    display: flex;
    align-items: center;
  }

  .user-space-item {
    height: 100%;
    color: inherit;
    padding: 0 10px;
    cursor: pointer;
    align-self: center;
    border-radius: 8px;

    a {
      color: inherit;

      i {
        font-size: 16px;
      }
    }
  }

  .user-space-item:hover {
    color: v-bind('token.colorPrimary');
    background-color: var(--hw-bg-hover) !important;
  }

  .setting {
    height: 100%;
    vertical-align: middle;
    display: flex;
    align-items: center;
    gap: 2px;
  }

  .operate-icon {
    margin-left: 4px;
  }
</style>
