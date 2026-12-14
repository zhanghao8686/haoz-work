/*
 * Haoz Work 企业控制台全局配置状态管理
 * 支持四套主题一键切换、图标风格切换以及旧版 SmartAdmin 缓存自动迁移
 */
import { defineStore } from 'pinia';
import { APP_CONFIG_VERSION, appDefaultConfig } from '/@/config/app-config';
import localStorageKeyConst from '/@/constants/local-storage-key-const';
import { smartSentry } from '/@/lib/smart-sentry';
import { AppConfig } from '/@/types/config';
import { localRead, localSave } from '/@/utils/local-util';
import { applyThemePresetToDom, getThemePreset, THEME_PRESETS, type IconStyleKey, type ThemePresetKey } from '/@/theme/presets';

let state: AppConfig = {
  ...appDefaultConfig,
};

const appConfigStr = localRead(localStorageKeyConst.APP_CONFIG);
let language = appDefaultConfig.language;
if (appConfigStr) {
  try {
    const parsed = JSON.parse(appConfigStr);
    // 若检测到旧版 SmartAdmin 缓存，自动迁移到 Haoz Work 新版默认视觉规范
    const isLegacySmartAdminConfig =
      !parsed.configVersion ||
      parsed.configVersion < APP_CONFIG_VERSION ||
      (typeof parsed.websiteName === 'string' && parsed.websiteName.includes('SmartAdmin'));

    if (isLegacySmartAdminConfig) {
      state = {
        ...appDefaultConfig,
        language: parsed.language || appDefaultConfig.language,
      };
      localSave(localStorageKeyConst.APP_CONFIG, JSON.stringify(state));
    } else {
      state = {
        ...appDefaultConfig,
        ...parsed,
      };
    }
    language = state.language;
  } catch (e) {
    smartSentry.captureError(e);
  }
}

// 初始化时立即把主题属性写入 html 根节点，避免首屏闪烁
applyThemePresetToDom(state.themePreset);

/**
 * 获取初始化的语言
 */
export const getInitializedLanguage = function () {
  return language;
};

export const useAppConfigStore = defineStore({
  id: 'appConfig',
  state: (): AppConfig => ({
    ...state,
    fullScreenFlag: false,
  }),
  actions: {
    /**
     * 一键切换整套视觉主题预设，并自动同步暗色模式、主色与侧边栏主题
     */
    setThemePreset(presetKey: ThemePresetKey) {
      const preset = getThemePreset(presetKey);
      const presetColorIndex = Math.max(
        0,
        THEME_PRESETS.findIndex((item) => item.key === preset.key)
      );
      this.themePreset = preset.key;
      this.darkModeFlag = preset.darkMode;
      this.sideMenuTheme = preset.sideMenuTheme;
      this.primaryColor = preset.primaryColor;
      this.colorIndex = presetColorIndex;
      this.borderRadius = preset.borderRadius;
      applyThemePresetToDom(preset.key);
      this.persistConfig();
    },

    /**
     * 切换侧边栏高级图标风格（双色 / 极细线性 / 态切高亮）
     */
    setIconStyle(iconStyle: IconStyleKey) {
      this.iconStyle = iconStyle;
      this.persistConfig();
    },

    /**
     * 持久化当前配置到浏览器本地存储
     */
    persistConfig() {
      const payload = { ...this.$state };
      delete payload.fullScreenFlag;
      localSave(localStorageKeyConst.APP_CONFIG, JSON.stringify(payload));
    },

    reset() {
      for (const k in appDefaultConfig) {
        (this as Record<string, any>)[k] = (appDefaultConfig as Record<string, any>)[k];
      }
      applyThemePresetToDom(this.themePreset);
      this.persistConfig();
    },

    showHelpDoc() {
      this.helpDocExpandFlag = true;
    },
    hideHelpDoc() {
      this.helpDocExpandFlag = false;
    },
    startFullScreen() {
      this.fullScreenFlag = true;
    },
    exitFullScreen() {
      this.fullScreenFlag = false;
    },
  },
});
