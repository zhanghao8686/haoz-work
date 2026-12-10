package net.lab1024.sa.admin.module.business.openwork.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 运营后台生成成员邀请链接的返回对象（仅返回这一次，管理员可直接复制发给员工）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class AdminInviteResultVO {

    /**
     * 一次性邀请令牌（ow_inv_ 开头）
     */
    private String inviteToken;

    /**
     * 员工激活页面的相对链接（拼接后端域名即可发给员工，如 /invite?token=ow_inv_xxx）
     */
    private String inviteUrl;
}
