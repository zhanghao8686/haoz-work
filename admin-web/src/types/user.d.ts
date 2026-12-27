import type { LocationQuery } from 'vue-router';

/** 后端返回的菜单和功能点，菜单树由客户端填充 children。 */
export interface MenuItem {
  menuId: number;
  parentId: number;
  menuName: string;
  menuType: number;
  icon: string;
  path: string;
  frameUrl: string;
  component: string;
  webPerms: string;
  apiPerms: string;
  contextMenuId?: number;
  visibleFlag: boolean;
  disabledFlag: boolean;
  disabled?: boolean;
  deletedFlag: boolean;
  frameFlag: boolean;
  cacheFlag: boolean;
  children?: MenuItem[];
}

/** 标签页只存可序列化的路由信息。 */
export interface UserTagNav {
  menuName: string;
  menuTitle: string;
  menuIcon?: string;
  menuQuery?: LocationQuery;
  fromMenuName?: string;
  fromMenuQuery?: LocationQuery;
}

export interface LoginResult {
  token: string;
  employeeId: number;
  gender?: number;
  email?: string;
  positionId?: number;
  remark?: string;
  disabledFlag: boolean;
  avatar: string;
  loginName: string;
  actualName: string;
  phone: string;
  departmentId: number;
  departmentName: string;
  needUpdatePwdFlag: boolean;
  administratorFlag: boolean;
  lastLoginIp: string;
  lastLoginIpRegion: string;
  lastLoginUserAgent: string;
  lastLoginTime: string;
  menuList: MenuItem[];
}

export interface UserState {
  token?: string;
  userInfo: LoginResult;
  pointsList?: MenuItem[];
  menuTree?: MenuItem[];
  menuList?: MenuItem[];
  tagNav?: UserTagNav[];
  keepAliveIncludes?: string[];
}
