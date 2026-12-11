package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 邮箱验证码核验登录入参（POST /api/auth/email-otp/verify-email）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenEmailOtpVerifyForm {

    /**
     * 员工工作邮箱
     */
    private String email;

    /**
     * 6 位数字验证码
     */
    private String otp;

    /**
     * 客户端类型（web / desktop）
     */
    private String clientType;
}
