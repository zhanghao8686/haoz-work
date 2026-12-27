<!--
  * Haoz Work 企业控制台主应用入口
-->
<template>
  <a-config-provider
    :locale="antdLocale"
    :theme="{
      algorithm: themeAlgorithm,
      token: {
        colorPrimary: activeColor.primaryColor,
        colorLink: activeColor.primaryColor,
        colorLinkActive: activeColor.activeColor,
        colorLinkHover: activeColor.hoverColor,
        colorIcon: activeColor.primaryColor,
        borderRadius: borderRadius,
        colorBgLayout: activePreset.antdToken.colorBgLayout,
        colorBgContainer: activePreset.antdToken.colorBgContainer,
        colorBgElevated: activePreset.antdToken.colorBgElevated,
        colorBorderSecondary: activePreset.antdToken.colorBorderSecondary,
      },
      components: {
        Button: {
          colorLink: activeColor.primaryColor,
          colorLinkActive: activeColor.activeColor,
          colorLinkHover: activeColor.hoverColor,
        },
        Icon: {
          colorIcon: activeColor.primaryColor,
        },
      },
    }"
    :transformCellText="transformCellText"
  >
    <!---全局loading--->
    <a-spin :spinning="spinning" tip="正在加载中..." size="large">
      <!--- 路由 -->
      <RouterView />
    </a-spin>
  </a-config-provider>
</template>

<script setup lang="ts">
  import dayjs from 'dayjs';
  import { computed, h, watch } from 'vue';
  import { messages } from '/@/i18n';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';
  import { useSpinStore } from '/@/store/modules/system/spin';
  import { Popover, theme } from 'ant-design-vue';
  import { themeColors } from '/@/theme/color';
  import { applyThemePresetToDom, getThemePreset } from '/@/theme/presets';
  import SmartCopyIcon from '/@/components/framework/smart-copy-icon/index.vue';

  const appConfigStore = useAppConfigStore();

  const antdLocale = computed(() => messages[appConfigStore.language === 'en_US' ? 'en_US' : 'zh_CN'].antdLocale);
  const dayjsLocale = computed(() => messages[appConfigStore.language === 'en_US' ? 'en_US' : 'zh_CN'].dayjsLocale);
  dayjs.locale(dayjsLocale.value);

  // 全局 loading
  const spinStore = useSpinStore();
  const spinning = computed(() => spinStore.loading);

  // 当前视觉预设与主色板
  const activePreset = computed(() => getThemePreset(appConfigStore.themePreset));
  const activeColor = computed(() => themeColors[appConfigStore.colorIndex] || themeColors[0]);

  watch(
    () => appConfigStore.themePreset,
    (presetKey) => {
      applyThemePresetToDom(presetKey);
    },
    { immediate: true }
  );

  // Ant Design Vue 4 算法组合
  const themeAlgorithm = computed(() => {
    const themeArray = [];
    themeArray.push(appConfigStore.darkModeFlag ? theme.darkAlgorithm : theme.defaultAlgorithm);
    if (appConfigStore.compactFlag) {
      themeArray.push(theme.compactAlgorithm);
    }
    return themeArray;
  });

  const borderRadius = computed(() => appConfigStore.borderRadius);

  function transformCellText({ text, column, index }: { text: any; column: any; record: any; index: number }) {
    if (column && column.textEllipsisFlag === true) {
      return h(
        Popover,
        { placement: 'bottom' },
        {
          default: () =>
            h(
              'div',
              {
                style: { whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' },
                id: `${column.dataIndex}${index}`,
              },
              text
            ),
          content: () =>
            h('div', { style: { display: 'flex' } }, [
              h('div', text),
              h(SmartCopyIcon, { value: document.getElementById(`${column.dataIndex}${index}`)?.innerText || String(text ?? '') }),
            ]),
        }
      );
    }
    return text;
  }

  const { useToken } = theme;
  const { token } = useToken();
</script>
<style lang="less">
  @color-bg-container: v-bind('token.colorBgContainer');

  :deep(.ant-table-column-sorters) {
    align-items: flex-start !important;
  }

  .smart-query-form {
    background-color: @color-bg-container;
    padding: 12px 16px;
    margin-bottom: 12px;
  }

  .smart-detail-header {
    background-color: @color-bg-container;
    padding: 10px;
  }
</style>
