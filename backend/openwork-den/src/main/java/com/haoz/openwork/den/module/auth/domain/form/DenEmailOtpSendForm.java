package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 邮箱验证码发送入参（POST /api/auth/email-otp/send-verification-otp）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenEmailOtpSendForm {

    /**
     * 接收验证码的员工工作邮箱
     */
    private String email;

    /**
     * 验证码用途类型（默认 sign-in）
     */
    private String type;
}
