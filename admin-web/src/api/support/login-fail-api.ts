/**
 * 登录锁定 api 封装
 *
 * @Author:    1024创新实验室-主任-卓大
 * @Date:      2023-10-17 18:02:37
 * @Copyright  1024创新实验室
 */
import { postRequest } from '/@/lib/axios';

export const loginFailApi = {

  /**
   * 分页查询  @author  1024创新实验室-主任-卓大
   */
  queryPage : (param: Record<string, unknown>) => {
    return postRequest('/support/protect/loginFail/queryPage', param);
  },

  /**
   * 批量删除  @author  1024创新实验室-主任-卓大
   */
  batchDelete: (idList: Array<number | string>) => {
      return postRequest('/support/protect/loginFail/batchDelete', idList);
  },

};
