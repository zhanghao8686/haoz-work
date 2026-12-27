import { defineStore } from 'pinia';
import { DICT_SPLIT } from '/@/constants/support/dict-const';
import _ from 'lodash';
import { dictApi } from '/@/api/support/dict-api';
import { smartSentry } from '/@/lib/smart-sentry';

interface Dictionary {
  dictCode: string;
  dictName: string;
  disabledFlag: boolean;
}
interface DictionaryValue extends Dictionary {
  dataLabel: string;
  dataValue: string;
  dictDisabledFlag: boolean;
  dataStyle: string;
  dictDataId: number;
  valueCode: string;
}

export const useDictStore = defineStore({
  id: 'dict',
  state: () => ({
    // 字典code集合
    dictList: [] as Dictionary[],
    // 字典集合
    dictMap: new Map<string, DictionaryValue[]>(),
  }),

  actions: {
    getDictList(){
      return this.dictList;
    },
    // 获取字典数据
    getDictData(dictCode: string) {
      if (!dictCode) {
        return [];
      }
      let dictDataList = this.dictMap.get(dictCode);
      return dictDataList ? dictDataList : [];
    },

    // 获取字典的值名称
    getDataList(dictCode: string, dataValue: number | string | undefined): DictionaryValue[] {
      if (dataValue == null || Number.isNaN(dataValue)) return [];
      const dictionary = this.getDictData(dictCode);
      return String(dataValue).split(DICT_SPLIT).flatMap(value => {
        const entry = dictionary.find(item => item.dataValue === value);
        return entry ? [entry] : [];
      });
    },
    getDataLabels(dictCode: string, dataValue: number | string | undefined) {
      if (_.isNil(dataValue) || _.isNaN(dataValue)) {
        return '';
      }

      let dict = this.getDictData(dictCode);
      if (dict.length === 0) {
        return '';
      }

      // 是数字的话，需要特殊处理
      if (_.isNumber(dataValue)) {
        let target = _.find(dict, { dataValue: String(dataValue) });
        return target ? target.dataLabel : '';
      }

      let valueArray = dataValue.split(DICT_SPLIT);
      let result = [];
      for (let item of valueArray) {
        let target = _.find(dict, { dataValue: item });
        if (target) {
          result.push(target.dataLabel);
        }
      }
      return result.join(DICT_SPLIT);
    },
    // 刷新字典
    async refreshData(){
      try{
        const dictRes = await dictApi.getAllDictData();
        this.initData(dictRes.data);
      }catch (e){
        smartSentry.captureError(e);
      }
    },
    // 初始化字典
    initData(dictDataList: DictionaryValue[]) {
      this.dictMap.clear();
      this.dictList = [];

      for (let data of dictDataList) {
        if (!_.some(this.dictList, { dictCode: data.dictCode })) {
          this.dictList.push({ dictCode: data.dictCode, dictName: data.dictName ,disabledFlag: data.dictDisabledFlag});
        }

        let dataArray = this.dictMap.get(data.dictCode);
        if (!dataArray) {
          dataArray = [];
          this.dictMap.set(data.dictCode, dataArray);
        }
        dataArray.push(data);
      }


    },
  },
});
