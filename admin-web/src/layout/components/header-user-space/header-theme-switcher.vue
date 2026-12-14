<!--
  * 顶栏右上角：四套视觉主题 + 图标风格 + 多标签栏 一键切换面板
-->
<template>
  <a-popover trigger="click" placement="bottomRight" overlayClassName="haoz-theme-popover">
    <template #content>
      <div class="theme-panel">
        <div class="panel-section">
          <div class="section-title">外观主题</div>
          <div class="preset-grid">
            <button
              v-for="preset in THEME_PRESETS"
              :key="preset.key"
              type="button"
              class="preset-card"
              :class="{ active: appConfigStore.themePreset === preset.key }"
              @click="onSelectPreset(preset.key)"
            >
              <span
                class="preset-swatch"
                :style="{ background: `linear-gradient(135deg, ${preset.swatchBg} 50%, ${preset.swatchAccent} 50%)` }"
              />
              <span class="preset-info">
                <span class="preset-name">{{ preset.name }}</span>
                <span class="preset-sub">{{ preset.subtitle }}</span>
              </span>
            </button>
          </div>
        </div>

        <div class="panel-divider" />

        <div class="panel-section">
          <div class="section-title">图标质感</div>
          <div class="icon-style-row">
            <button
              v-for="opt in ICON_STYLE_OPTIONS"
              :key="opt.key"
              type="button"
              class="icon-pill"
              :class="{ active: appConfigStore.iconStyle === opt.key }"
              @click="onSelectIconStyle(opt.key)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="panel-divider" />

        <div class="panel-switch-row">
          <div>
            <div class="switch-label">顶部多标签栏</div>
            <div class="switch-desc">关闭后界面更清爽</div>
          </div>
          <a-switch :checked="appConfigStore.pageTagFlag" size="small" @change="onTogglePageTag" />
        </div>
      </div>
    </template>

    <a-tooltip placement="bottom" title="一键切换主题与图标风格">
      <button type="button" class="theme-trigger-btn">
        <span
          class="trigger-dot"
          :style="{ background: `linear-gradient(135deg, ${currentPreset.swatchBg} 45%, ${currentPreset.swatchAccent} 45%)` }"
        />
        <span class="trigger-label">{{ currentPreset.name }}</span>
      </button>
    </a-tooltip>
  </a-popover>
</template>

<script setup lang="ts">
  import { computed } from 'vue';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';
  import {
    getThemePreset,
    ICON_STYLE_OPTIONS,
    THEME_PRESETS,
    type IconStyleKey,
    type ThemePresetKey,
  } from '/@/theme/presets';

  const appConfigStore = useAppConfigStore();
  const currentPreset = computed(() => getThemePreset(appConfigStore.themePreset));

  function onSelectPreset(key: ThemePresetKey) {
    appConfigStore.setThemePreset(key);
  }

  function onSelectIconStyle(style: IconStyleKey) {
    appConfigStore.setIconStyle(style);
  }

  function onTogglePageTag(checked: boolean) {
    appConfigStore.$patch({ pageTagFlag: checked });
    appConfigStore.persistConfig();
  }
</script>

<style lang="less" scoped>
  .theme-trigger-btn {
    display: inline-flex;
    align-items: center;
    gap: 7px;
    height: 32px;
    padding: 0 11px;
    border-radius: 8px;
    border: 1px solid var(--hw-border);
    background: var(--hw-bg-subtle);
    color: var(--hw-text-primary);
    font-size: 12px;
    font-weight: 500;
    cursor: pointer;
    transition: all 0.15s ease;

    &:hover {
      border-color: var(--hw-border-strong);
      background: var(--hw-bg-hover);
    }
  }

  .trigger-dot {
    width: 14px;
    height: 14px;
    border-radius: 4px;
    border: 1px solid rgba(128, 128, 128, 0.3);
    flex-shrink: 0;
  }

  .theme-panel {
    width: 300px;
    padding: 4px 2px;
  }

  .section-title {
    font-size: 12px;
    font-weight: 600;
    color: var(--hw-text-muted);
    margin-bottom: 10px;
  }

  .preset-grid {
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .preset-card {
    display: flex;
    align-items: center;
    gap: 10px;
    width: 100%;
    padding: 9px 11px;
    border-radius: 10px;
    border: 1px solid var(--hw-border);
    background: var(--hw-bg-card);
    cursor: pointer;
    text-align: left;
    transition: all 0.15s ease;

    &:hover {
      border-color: var(--hw-border-strong);
      background: var(--hw-bg-hover);
    }

    &.active {
      border-color: var(--hw-accent);
      background: var(--hw-accent-soft);
    }
  }

  .preset-swatch {
    width: 24px;
    height: 24px;
    border-radius: 7px;
    border: 1px solid rgba(128, 128, 128, 0.25);
    flex-shrink: 0;
  }

  .preset-info {
    display: flex;
    flex-direction: column;
    gap: 1px;
    min-width: 0;
  }

  .preset-name {
    font-size: 13px;
    font-weight: 600;
    color: var(--hw-text-primary);
  }

  .preset-sub {
    font-size: 11px;
    color: var(--hw-text-muted);
  }

  .panel-divider {
    height: 1px;
    background: var(--hw-border);
    margin: 12px 0;
  }

  .icon-style-row {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 6px;
  }

  .icon-pill {
    padding: 6px 4px;
    font-size: 12px;
    font-weight: 500;
    border-radius: 8px;
    border: 1px solid var(--hw-border);
    background: var(--hw-bg-card);
    color: var(--hw-text-secondary);
    cursor: pointer;
    transition: all 0.15s ease;

    &:hover {
      border-color: var(--hw-border-strong);
      color: var(--hw-text-primary);
    }

    &.active {
      border-color: var(--hw-accent);
      background: var(--hw-accent-soft);
      color: var(--hw-accent-soft-text);
      font-weight: 600;
    }
  }

  .panel-switch-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  .switch-label {
    font-size: 13px;
    font-weight: 500;
    color: var(--hw-text-primary);
  }

  .switch-desc {
    font-size: 11px;
    color: var(--hw-text-muted);
  }
</style>
