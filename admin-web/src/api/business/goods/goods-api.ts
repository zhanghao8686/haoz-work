/*
 * @Description:
 * @Author: zhuoda
 * @Date: 2021-11-05
 * @LastEditTime: 2022-06-23
 * @LastEditors: zhuoda
 */
import {postRequest, getRequest, getDownload} from '/@/lib/axios';

export const goodsApi = {
  // 添加商品 @author zhuoda
  addGoods: (param: Record<string, unknown>) => {
    return postRequest('/goods/add', param);
  },
  // 删除 @author zhuoda
  deleteGoods: (goodsId: string | number) => {
    return getRequest(`/goods/delete/${goodsId}`);
  },
  // 批量 @author zhuoda
  batchDelete: (goodsIdList: Array<number | string>) => {
    return postRequest('/goods/batchDelete', goodsIdList);
  },
  // 分页查询 @author zhuoda
  queryGoodsList: (param: Record<string, unknown>) => {
    return postRequest('/goods/query', param);
  },
  // 更新商品 @author zhuoda
  updateGoods: (param: Record<string, unknown>) => {
    return postRequest('/goods/update', param);
  },

  // 导入 @author 卓大
  importGoods : (file: FormData) =>{
    return postRequest('/goods/importGoods',file);
  },

  // 导出 @author 卓大
  exportGoods : () =>{
    return getDownload('/goods/exportGoods');
  }
};
