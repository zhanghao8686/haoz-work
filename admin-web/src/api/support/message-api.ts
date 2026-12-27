import { getRequest, postRequest } from '/@/lib/axios';

export const messageApi = {
  // 通知消息-分页查询
  queryMessage: (param: Record<string, unknown>) => {
    return postRequest('/support/message/queryMyMessage', param);
  },
  // 通知消息-查询未读消息数
  queryUnreadCount: () => {
    return getRequest('/support/message/getUnreadCount');
  },
  // 通知消息-标记已读
  updateReadFlag: (messageId: string | number) => {
    return getRequest(`/support/message/read/${messageId}`);
  },

  //通知消息-分页查询   @author 卓大
  queryAdminMessage: (param: Record<string, unknown>) => {
    return postRequest('/message/query', param);
  },

  //通知消息-新建  @author 卓大
  sendMessages: (param: Record<string, unknown>[]) => {
    return postRequest('/message/sendMessages', param);
  },

  //通知消息-删除 @author 卓大
  deleteMessage: (messageId: string | number) => {
    return getRequest(`/message/delete/${messageId}`);
  },
};
