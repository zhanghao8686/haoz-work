<template>
  <template v-if="props.showStyle">
    <template v-for="(item, index) in dataList" :key="item.dictDataId">
      <span v-if="item.color" :style="{ color: String(token[item.color as keyof typeof token]) }"> {{ item.dataLabel }} </span>
      <span v-else>{{ item.dataLabel }}</span>
      {{ index < dataList.length - 1 ? ',' : '' }}
    </template>
  </template>
  <!--����ʾ���Ե���ɫ��ʾ-->
  <template v-else>
    <span>{{ labels }}</span>
  </template>
</template>

<script setup lang="ts">
  import { computed } from 'vue';
  import { useDictStore } from '/@/store/modules/system/dict';
  import { theme } from 'ant-design-vue';
  import { DICT_DATA_STYLE_ENUM } from '/@/constants/support/dict-const';

  const props = defineProps({
    dictCode: { type: String, required: true },
    dataValue: [String, Number],
    showStyle: { type: Boolean, default: false },
  });

  const labels = computed(() => useDictStore().getDataLabels(props.dictCode, props.dataValue));
  const dataList = computed(() =>
    useDictStore().getDataList(props.dictCode, props.dataValue).map(item => {
      const style = item.dataStyle?.toUpperCase() as keyof typeof DICT_DATA_STYLE_ENUM;
      return { ...item, color: DICT_DATA_STYLE_ENUM[style]?.color };
    })
  );

  const { useToken } = theme;
  const { token } = useToken();
</script>
