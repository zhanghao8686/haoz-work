<!--
  * 侧边栏递归子菜单（使用 HaozIcon 高级图标体系）
-->
<template>
  <a-sub-menu :key="menuInfo.menuId">
    <template #icon>
      <HaozIcon :name="menuInfo.icon" />
    </template>
    <template #title>{{ menuInfo.menuName }}</template>
    <template v-for="item in menuInfo.children" :key="item.menuId">
      <template v-if="item.visibleFlag && !item.disabledFlag">
        <template v-if="!item.children">
          <a-menu-item :key="item.menuId" @click="turnToPage(item)">
            <template #icon>
              <HaozIcon :name="item.icon" :active="selectedKeys.includes(item.menuId)" />
            </template>
            {{ item.menuName }}
          </a-menu-item>
        </template>
        <template v-else>
          <SubMenu :menu-info="item" :selected-keys="selectedKeys" :key="item.menuId" @turnToPage="turnToPage" />
        </template>
      </template>
    </template>
  </a-sub-menu>
</template>
<script setup lang="ts">
  import HaozIcon from '/@/components/framework/haoz-icon/index.vue';

  defineProps({
    menuInfo: {
      type: Object,
      default: () => ({}),
    },
    selectedKeys: {
      type: Array,
      default: () => [],
    },
  });

  const emits = defineEmits(['turnToPage']);
  const turnToPage = (menu: any) => {
    emits('turnToPage', menu);
  };
</script>
