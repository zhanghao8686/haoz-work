/*
 * Haoz Work 企业控制台应用配置类型定义
 */
import type { IconStyleKey, ThemePresetKey } from '/@/theme/presets';

export type LanguageType = 'zh_CN' | 'en' | 'ru' | 'ja' | 'ko';

export type LayoutType = 'side' | 'side-expand';

export type ThemeType = 'light' | 'dark';

export interface AppConfig {
  // 配置版本号，用于从旧版 SmartAdmin 缓存自动迁移
  configVersion: number;
  // i18n 语言选择
  language: LanguageType;
  // 布局
  layout: string;
  // 主题预设（四套风格一键切换）
  themePreset: ThemePresetKey;
  // 侧栏图标呈现风格
  iconStyle: IconStyleKey;
  // 夜间模式
  darkModeFlag: boolean;
  // 侧边菜单主题
  sideMenuTheme: ThemeType;
  // 菜单单展开模式
  menuSingleExpandFlag: boolean;
  // 标签页位置
  pageTagLocation: string;
  // 侧边菜单宽度
  sideMenuWidth: number;
  // 主题颜色索引
  colorIndex: number;
  // 顶部菜单页面宽度
  pageWidth: string;
  // 圆角
  borderRadius: number;
  // 标签页
  pageTagFlag: boolean;
  // 标签页样式
  pageTagStyle: string;
  // 面包屑
  breadCrumbFlag: boolean;
  // 页脚
  footerFlag: boolean;
  // 帮助文档
  helpDocFlag: boolean;
  // 帮助文档默认展开
  helpDocExpandFlag: boolean;
  // 水印
  watermarkFlag: boolean;
  // 网站名称
  websiteName: string;
  // 主题颜色
  primaryColor: string;
  // 紧凑
  compactFlag: boolean;
  // 全屏状态
  fullScreenFlag?: boolean;
}
