<!--
  * Haoz Work 高级图标统一封装组件
  * 将后端动态菜单的 AntD 图标名称智能映射到 @phosphor-icons/vue，
  * 支持双色（duotone）、极细线性（regular）、态切高亮（solid-active）三种风格一键切换
-->
<template>
  <component
    v-if="phosphorIcon"
    :is="phosphorIcon"
    :size="size"
    :weight="resolvedWeight"
    class="haoz-ph-icon"
  />
  <component v-else-if="fallbackAntIcon" :is="fallbackAntIcon" />
</template>

<script setup lang="ts">
  import { computed } from 'vue';
  import * as antIcons from '@ant-design/icons-vue';
  import {
    PhSquaresFour,
    PhBuildings,
    PhUsersThree,
    PhUserCircle,
    PhCpu,
    PhCloud,
    PhPlugsConnected,
    PhPuzzlePiece,
    PhShieldCheck,
    PhKey,
    PhChartLineUp,
    PhScroll,
    PhGearSix,
    PhSlidersHorizontal,
    PhFolderOpen,
    PhFileText,
    PhDatabase,
    PhLockKey,
    PhBell,
    PhSparkle,
    PhCheckCircle,
    PhBriefcase,
    PhCode,
    PhClockCounterClockwise,
    PhWrench,
    PhListBullets,
    PhBookOpen,
    PhGlobe,
    PhDesktop,
    PhTerminalWindow,
    PhTag,
    PhTreeStructure,
    PhRocketLaunch,
  } from '@phosphor-icons/vue';
  import { useAppConfigStore } from '/@/store/modules/system/app-config';

  const props = defineProps({
    name: {
      type: String,
      default: '',
    },
    size: {
      type: Number,
      default: 18,
    },
    active: {
      type: Boolean,
      default: false,
    },
  });

  const appConfigStore = useAppConfigStore();

  /**
   * 常见 AntD 菜单图标名 -> Phosphor 高级图标组件映射表
   */
  const ICON_MAP: Record<string, any> = {
    HomeOutlined: PhSquaresFour,
    DashboardOutlined: PhSquaresFour,
    AppstoreOutlined: PhSquaresFour,
    AppstoreAddOutlined: PhPuzzlePiece,
    ApartmentOutlined: PhBuildings,
    ClusterOutlined: PhTreeStructure,
    TeamOutlined: PhUsersThree,
    UserOutlined: PhUserCircle,
    UserSwitchOutlined: PhUserCircle,
    CloudServerOutlined: PhCpu,
    CloudOutlined: PhCloud,
    CloudSyncOutlined: PhCloud,
    ApiOutlined: PhPlugsConnected,
    BranchesOutlined: PhPlugsConnected,
    LinkOutlined: PhPlugsConnected,
    BlockOutlined: PhPuzzlePiece,
    ShopOutlined: PhPuzzlePiece,
    SafetyCertificateOutlined: PhShieldCheck,
    SafetyOutlined: PhShieldCheck,
    SecurityScanOutlined: PhShieldCheck,
    LockOutlined: PhLockKey,
    KeyOutlined: PhKey,
    BarChartOutlined: PhChartLineUp,
    LineChartOutlined: PhChartLineUp,
    PieChartOutlined: PhChartLineUp,
    FundOutlined: PhChartLineUp,
    AuditOutlined: PhScroll,
    FileProtectOutlined: PhScroll,
    FileSearchOutlined: PhScroll,
    SettingOutlined: PhGearSix,
    ControlOutlined: PhSlidersHorizontal,
    ToolOutlined: PhWrench,
    FolderOutlined: PhFolderOpen,
    FolderOpenOutlined: PhFolderOpen,
    FileTextOutlined: PhFileText,
    ProfileOutlined: PhFileText,
    DatabaseOutlined: PhDatabase,
    HddOutlined: PhDatabase,
    BellOutlined: PhBell,
    NotificationOutlined: PhBell,
    RobotOutlined: PhSparkle,
    ExperimentOutlined: PhSparkle,
    CheckSquareOutlined: PhCheckCircle,
    CheckCircleOutlined: PhCheckCircle,
    SolutionOutlined: PhBriefcase,
    CodeOutlined: PhCode,
    ConsoleSqlOutlined: PhTerminalWindow,
    HistoryOutlined: PhClockCounterClockwise,
    ClockCircleOutlined: PhClockCounterClockwise,
    UnorderedListOutlined: PhListBullets,
    BarsOutlined: PhListBullets,
    BookOutlined: PhBookOpen,
    ReadOutlined: PhBookOpen,
    GlobalOutlined: PhGlobe,
    DesktopOutlined: PhDesktop,
    LaptopOutlined: PhDesktop,
    TagOutlined: PhTag,
    TagsOutlined: PhTag,
    RocketOutlined: PhRocketLaunch,
  };

  const phosphorIcon = computed(() => {
    if (!props.name) return null;
    return ICON_MAP[props.name] || null;
  });

  const fallbackAntIcon = computed(() => {
    if (!props.name) return null;
    return (antIcons as Record<string, any>)[props.name] || null;
  });

  const resolvedWeight = computed(() => {
    const style = appConfigStore.iconStyle || 'duotone';
    if (style === 'regular') {
      return 'regular';
    }
    if (style === 'solid-active') {
      return props.active ? 'fill' : 'regular';
    }
    return 'duotone';
  });
</script>

<style lang="less" scoped>
  .haoz-ph-icon {
    display: inline-block;
    vertical-align: -0.18em;
    flex-shrink: 0;
  }
</style>
