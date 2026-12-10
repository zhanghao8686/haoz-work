package com.haoz.openwork.den.module.auth.domain.form;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 被邀请员工接受邀请并设置登录密码的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenAcceptInviteForm {

    /**
     * 管理员发出的一次性邀请令牌（ow_inv_ 开头）
     */
    @NotBlank(message = "邀请令牌不能为空")
    private String token;

    /**
     * 员工姓名或昵称
     */
    @NotBlank(message = "姓名不能为空")
    private String displayName;

    /**
     * 员工设置的登录密码（至少 6 位）
     */
    @NotBlank(message = "密码不能为空")
    private String password;
}
