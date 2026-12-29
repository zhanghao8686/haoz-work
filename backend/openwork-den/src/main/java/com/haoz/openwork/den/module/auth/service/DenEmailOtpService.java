package com.haoz.openwork.den.module.auth.service;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.sso.service.DenSsoPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;

/**
 * 邮箱 6 位一次性验证码（OTP）签发与核验服务（基于 Redis 5 分钟有效 + 60 秒限频）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DenEmailOtpService {

    private static final String OTP_KEY_PREFIX = "openwork:den:otp:code:";
    private static final String OTP_RL_PREFIX = "openwork:den:otp:rl:";
    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    private static final Duration RATE_LIMIT_TTL = Duration.ofSeconds(60);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final DenSsoPolicy ssoPolicy;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 为指定邮箱生成 6 位数字验证码并写入 Redis（60 秒内重复发送返回 429）。
     *
     * @param email 目标邮箱
     * @return 生成的 6 位验证码（仅供开发/测试环境或邮件网关投递使用，严禁打印到生产日志）
     */
    public String sendOtp(String email) {
        String normalized = normalizeEmail(email);
        ssoPolicy.requireLocalLoginAllowed(normalized);
        String rlKey = OTP_RL_PREFIX + normalized;
        Boolean allowed = stringRedisTemplate.opsForValue().setIfAbsent(rlKey, "1", RATE_LIMIT_TTL);
        if (!Boolean.TRUE.equals(allowed)) {
            throw DenApiException.tooManyRequests("otp_rate_limited", "验证码发送过于频繁，请 60 秒后再试");
        }
        String code = String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
        stringRedisTemplate.opsForValue().set(OTP_KEY_PREFIX + normalized, code, OTP_TTL);
        log.info("已为邮箱 {} 生成 5 分钟有效的登录验证码", maskEmail(normalized));
        return code;
    }

    /**
     * 核验并一次性消费邮箱验证码；校验失败抛出 401。
     *
     * @param email 邮箱
     * @param otp   用户输入的 6 位验证码
     */
    public void verifyAndConsume(String email, String otp) {
        String normalized = normalizeEmail(email);
        ssoPolicy.requireLocalLoginAllowed(normalized);
        if (StringUtils.isBlank(otp)) {
            throw DenApiException.unauthorized("请输入邮箱验证码");
        }
        String key = OTP_KEY_PREFIX + normalized;
        String stored = stringRedisTemplate.opsForValue().get(key);
        if (stored == null || !stored.equals(otp.trim())) {
            throw DenApiException.unauthorized("验证码无效或已过期");
        }
        stringRedisTemplate.delete(key);
        stringRedisTemplate.delete(OTP_RL_PREFIX + normalized);
    }

    /**
     * 清理指定邮箱的限频标记（仅供自动化测试清理状态）。
     */
    public void clearState(String email) {
        String normalized = normalizeEmail(email);
        stringRedisTemplate.delete(OTP_KEY_PREFIX + normalized);
        stringRedisTemplate.delete(OTP_RL_PREFIX + normalized);
    }

    private String normalizeEmail(String email) {
        if (StringUtils.isBlank(email) || !email.contains("@")) {
            throw DenApiException.badRequest("invalid_email", "请输入有效的工作邮箱");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 2) {
            return "***" + email.substring(Math.max(at, 0));
        }
        return email.substring(0, 2) + "***" + email.substring(at);
    }
}
