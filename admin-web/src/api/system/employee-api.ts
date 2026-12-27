/*
 *  员工
 *
 * @Author:    1024创新实验室-主任：卓大
 * @Date:      2022-09-03 21:59:15
 * @Wechat:    zhuda1024
 * @Email:     lab1024@163.com
 * @Copyright  1024创新实验室 （ https://1024lab.net ），Since 2012
 */

import { getRequest, postEncryptRequest, postRequest } from '/@/lib/axios';

export const employeeApi = {
  /**
   * 查询所有员工 @author 卓大
   */
  queryAll: (params?: { disabledFlag?: boolean }) => {
    return getRequest<import('/@/types/admin').Employee[]>('/employee/queryAll', params);
  },
  /**
   * 员工管理查询
   */
  queryEmployee: (params: Record<string, unknown>) => {
    return postRequest('/employee/query', params);
  },
  /**
   * 添加员工
   */
  addEmployee: (params: Record<string, unknown>) => {
    return postRequest('/employee/add', params);
  },
  /**
   * 更新员工信息
   */
  updateEmployee: (params: Record<string, unknown>) => {
    return postRequest('/employee/update', params);
  },
  /**
   * 更新员工个人中心信息
   */
  updateCenter: (params: Record<string, unknown>) => {
    return postRequest('/employee/update/center', params);
  },
  /**
   * 更新登录人头像
   */
  updateAvatar: (params: Record<string, unknown>) => {
    return postRequest('/employee/update/avatar', params);
  },
  /**
   * 删除员工
   */
  deleteEmployee: (employeeId: string | number) => {
    return getRequest(`/employee/delete/${employeeId}`);
  },
  /**
   * 批量删除员工
   */
  batchDeleteEmployee: (employeeIdList: Array<number | string>) => {
    return postRequest('/employee/update/batch/delete', employeeIdList);
  },
  /**
   * 批量调整员工部门
   */
  batchUpdateDepartmentEmployee: (updateParam: Record<string, unknown>) => {
    return postRequest('/employee/update/batch/department', updateParam);
  },
  /**
   * 重置员工密码
   */
  resetPassword: (employeeId: string | number) => {
    return getRequest(`/employee/update/password/reset/${employeeId}`);
  },
  /**
   * 修改密码
   */
  updateEmployeePassword: (param: Record<string, unknown>) => {
    return postEncryptRequest('/employee/update/password', param);
  },
  /**
   * 获取密码复杂度
   */
  getPasswordComplexityEnabled: () => {
    return getRequest('/employee/getPasswordComplexityEnabled');
  },
  /**
   * 更新员工禁用状态
   */
  updateDisabled: (employeeId: string | number) => {
    return getRequest(`/employee/update/disabled/${employeeId}`);
  },
  /**
   * 查询员工-根据部门id
   */
  queryEmployeeByDeptId: (departmentId: string | number) => {
    return getRequest(`/employee/getAllEmployeeByDepartmentId/${departmentId}`);
  },
};
