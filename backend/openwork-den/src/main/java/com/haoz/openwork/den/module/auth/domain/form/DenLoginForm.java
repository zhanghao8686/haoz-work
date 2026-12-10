package com.haoz.openwork.den.module.auth.domain.form;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 邮箱密码登录请求表单。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenLoginForm {

    /**
     * 登录邮箱
     */
    @NotBlank(message = "邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    private String email;

    /**
     * 登录密码
     */
    @NotBlank(message = "密码不能为空")
    private String password;

    /**
     * 客户端类型（web/desktop/cli，默认 web）
     */
    private String clientType;
}
