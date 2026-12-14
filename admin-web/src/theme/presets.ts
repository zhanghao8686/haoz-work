/**
 * Haoz Work 企业控制台多主题预设与图标风格配置
 */

export type ThemePresetKey = 'obsidian' | 'editorial' | 'cobalt' | 'midnight';
export type IconStyleKey = 'duotone' | 'regular' | 'solid-active';

export interface ThemePresetDefinition {
  key: ThemePresetKey;
  name: string;
  subtitle: string;
  darkMode: boolean;
  sideMenuTheme: 'light' | 'dark';
  swatchBg: string;
  swatchAccent: string;
  primaryColor: string;
  hoverColor: string;
  activeColor: string;
  borderRadius: number;
  antdToken: {
    colorBgLayout: string;
    colorBgContainer: string;
    colorBgElevated: string;
    colorBorderSecondary: string;
    colorText: string;
    colorTextSecondary: string;
  };
}

export const THEME_PRESETS: ThemePresetDefinition[] = [
  {
    key: 'obsidian',
    name: '极简炭黑',
    subtitle: 'Linear / Vercel · 冷静克制',
    darkMode: false,
    sideMenuTheme: 'light',
    swatchBg: '#FAFAFA',
    swatchAccent: '#18181B',
    primaryColor: '#18181B',
    hoverColor: '#3F3F46',
    activeColor: '#09090B',
    borderRadius: 8,
    antdToken: {
      colorBgLayout: '#FAFAFA',
      colorBgContainer: '#FFFFFF',
      colorBgElevated: '#FFFFFF',
      colorBorderSecondary: '#E4E4E7',
      colorText: '#18181B',
      colorTextSecondary: '#52525B',
    },
  },
  {
    key: 'editorial',
    name: '暖陶纸感',
    subtitle: 'Claude / Notion · 温润耐看',
    darkMode: false,
    sideMenuTheme: 'light',
    swatchBg: '#F9F7F3',
    swatchAccent: '#C45A3B',
    primaryColor: '#C45A3B',
    hoverColor: '#D66D4E',
    activeColor: '#A9492D',
    borderRadius: 10,
    antdToken: {
      colorBgLayout: '#F9F7F3',
      colorBgContainer: '#FFFFFF',
      colorBgElevated: '#FFFFFF',
      colorBorderSecondary: '#E6E0D4',
      colorText: '#1F1C18',
      colorTextSecondary: '#575046',
    },
  },
  {
    key: 'cobalt',
    name: '精准靛蓝',
    subtitle: 'Stripe 旗舰风 · 商务信任',
    darkMode: false,
    sideMenuTheme: 'light',
    swatchBg: '#F7F9FC',
    swatchAccent: '#4F46E5',
    primaryColor: '#4F46E5',
    hoverColor: '#6366F1',
    activeColor: '#4338CA',
    borderRadius: 8,
    antdToken: {
      colorBgLayout: '#F7F9FC',
      colorBgContainer: '#FFFFFF',
      colorBgElevated: '#FFFFFF',
      colorBorderSecondary: '#E2E8F0',
      colorText: '#0F172A',
      colorTextSecondary: '#475569',
    },
  },
  {
    key: 'midnight',
    name: '暗夜微光',
    subtitle: 'Raycast / Resend · AI 网关感',
    darkMode: true,
    sideMenuTheme: 'dark',
    swatchBg: '#09090B',
    swatchAccent: '#8B5CF6',
    primaryColor: '#8B5CF6',
    hoverColor: '#A78BFA',
    activeColor: '#7C3AED',
    borderRadius: 8,
    antdToken: {
      colorBgLayout: '#09090B',
      colorBgContainer: '#121215',
      colorBgElevated: '#18181B',
      colorBorderSecondary: 'rgba(255, 255, 255, 0.09)',
      colorText: '#FAFAFA',
      colorTextSecondary: '#A1A1AA',
    },
  },
];

export const ICON_STYLE_OPTIONS: Array<{ key: IconStyleKey; label: string; desc: string }> = [
  { key: 'duotone', label: '双色精致', desc: 'Phosphor 双色填充' },
  { key: 'regular', label: '极细线性', desc: '1.5px 极简描边' },
  { key: 'solid-active', label: '态切高亮', desc: '选中实心 / 默认线性' },
];

/**
 * 按 key 获取主题预设，未命中时回退到极简炭黑
 */
export function getThemePreset(key?: string): ThemePresetDefinition {
  return THEME_PRESETS.find((item) => item.key === key) || THEME_PRESETS[0];
}

/**
 * 将当前主题预设同步到 html 根节点，驱动全局 CSS 变量即时换肤
 */
export function applyThemePresetToDom(key?: string): void {
  const preset = getThemePreset(key);
  if (typeof document !== 'undefined' && document.documentElement) {
    document.documentElement.setAttribute('data-haoz-theme', preset.key);
  }
}
