/*
 * Haoz Work 企业控制台默认配置
 */
import type { AppConfig } from '/@/types/config';

export const APP_CONFIG_VERSION = 2;

export const appDefaultConfig: AppConfig = {
  // 配置版本（用于平滑清理旧版 SmartAdmin 浏览器缓存）
  configVersion: APP_CONFIG_VERSION,
  // i18n 语言选择
  language: 'zh_CN',
  // 布局: side 或者 side-expand 或者 top
  layout: 'side',
  // 默认主题预设：极简炭黑（支持在右上角一键切换四套主题）
  themePreset: 'obsidian',
  // 默认侧栏图标风格：Phosphor 双色精致
  iconStyle: 'duotone',
  // 侧边菜单宽度
  sideMenuWidth: 224,
  // 标签页位置
  pageTagLocation: 'center',
  // 夜间模式
  darkModeFlag: false,
  // 菜单主题
  sideMenuTheme: 'light',
  // 主题颜色索引（0 对应极简炭黑）
  colorIndex: 0,
  // 顶部菜单页面宽度
  pageWidth: '99%',
  // 圆角
  borderRadius: 8,
  // 菜单展开模式
  menuSingleExpandFlag: true,
  // 默认关闭多标签页以保持界面极简，可在右上角主题面板随时一键开启
  pageTagFlag: false,
  // 标签页样式
  pageTagStyle: 'default',
  // 面包屑
  breadCrumbFlag: true,
  // 默认隐藏页脚
  footerFlag: false,
  // 默认隐藏旧版帮助文档边栏
  helpDocFlag: false,
  // 帮助文档默认展开
  helpDocExpandFlag: false,
  // 默认关闭水印
  watermarkFlag: false,
  // 网站名称
  websiteName: 'Haoz Work',
  // 主题颜色
  primaryColor: '#18181B',
  // 紧凑
  compactFlag: false,
};
