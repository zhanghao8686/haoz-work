package com.haoz.openwork.den.module.auth.controller;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.domain.form.DenEmailOtpSendForm;
import com.haoz.openwork.den.module.auth.domain.form.DenEmailOtpVerifyForm;
import com.haoz.openwork.den.module.auth.domain.form.DenLoginForm;
import com.haoz.openwork.den.module.auth.domain.vo.DenLoginVO;
import com.haoz.openwork.den.module.auth.domain.vo.DenSimpleOkVO;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.auth.service.DenEmailOtpService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户端 Better-Auth 风格认证兼容接口（/api/auth/**），消除退出登录 404 并支持邮箱直登与 OTP 验证码登录。
 *
 * @author haoz
 * @date 2026-12-11
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class DenBetterAuthCompatController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final DenAuthService authService;
    private final DenEmailOtpService emailOtpService;

    /**
     * 兼容客户端退出登录接口：携带 Bearer 令牌时吊销服务端会话，未携带也幂等返回成功。
     */
    @PostMapping("/sign-out")
    public DenSimpleOkVO signOut(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (StringUtils.isNotBlank(authorization) && authorization.startsWith(BEARER_PREFIX)) {
            authService.revokeSessionByRawToken(authorization.substring(BEARER_PREFIX.length()));
        }
        return DenSimpleOkVO.builder()
                .ok(true)
                .success(true)
                .message("已退出登录")
                .build();
    }

    /**
     * 兼容客户端邮箱密码直登接口（与 /v1/auth/login 共用同一鉴权与会话签发逻辑）。
     */
    @PostMapping("/sign-in/email")
    public DenLoginVO signInEmail(@RequestBody DenLoginForm form) {
        if (form == null || StringUtils.isBlank(form.getEmail()) || StringUtils.isBlank(form.getPassword())) {
            throw DenApiException.badRequest("invalid_credentials", "请填写工作邮箱和密码");
        }
        return authService.loginWithPassword(form.getEmail(), form.getPassword(), form.getClientType());
    }

    /**
     * 发送 6 位邮箱登录验证码（60 秒限频，5 分钟有效）。
     */
    @PostMapping("/email-otp/send-verification-otp")
    public DenSimpleOkVO sendEmailOtp(@RequestBody DenEmailOtpSendForm form) {
        if (form == null || StringUtils.isBlank(form.getEmail())) {
            throw DenApiException.badRequest("invalid_email", "请填写工作邮箱");
        }
        String message = emailOtpService.sendOtp(form.getEmail());
        return DenSimpleOkVO.builder()
                .ok(true)
                .success(true)
                .message(message)
                .build();
    }

    /**
     * 校验 6 位邮箱验证码并签发正式 Bearer 会话令牌。
     */
    @PostMapping("/email-otp/verify-email")
    public DenLoginVO verifyEmailOtp(@RequestBody DenEmailOtpVerifyForm form) {
        if (form == null || StringUtils.isBlank(form.getEmail()) || StringUtils.isBlank(form.getOtp())) {
            throw DenApiException.badRequest("invalid_otp", "请填写工作邮箱与验证码");
        }
        emailOtpService.verifyAndConsume(form.getEmail(), form.getOtp());
        return authService.loginByVerifiedEmail(form.getEmail(), form.getClientType());
    }
}
