package com.haoz.openwork.den.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.org.dao.DenUserDao;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;
import com.haoz.openwork.den.module.sso.service.DenSsoPolicy;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 邮箱登录验证码。邮件服务接受投递后才启用验证码，开发态可在隔离 Redis 中模拟。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Service
@RequiredArgsConstructor
public class DenEmailOtpService {
    private static final String CODE = "openwork:den:otp:code:";
    private static final String RATE = "openwork:den:otp:rl:";
    private static final String FAILURES = "openwork:den:otp:failures:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration RATE_TTL = Duration.ofSeconds(60);

    // 超时返回的旧投递不能覆盖后发的验证码。只有本次请求仍持有限频标记才能启用。
    private static final RedisScript<Long> ACTIVATE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[2], ARGV[2], 'EX', 300)
            redis.call('DEL', KEYS[3])
            return 1
            """, Long.class);

    // 比对、累计失败和消费一次完成。失败次数与验证码一起过期，重发限频保持独立。
    private static final RedisScript<Long> VERIFY = RedisScript.of("""
            local code = redis.call('GET', KEYS[1])
            if not code then return 0 end
            if code == ARGV[1] then
                redis.call('DEL', KEYS[1], KEYS[2])
                return 1
            end
            local attempts = redis.call('INCR', KEYS[2])
            redis.call('PEXPIRE', KEYS[2], redis.call('PTTL', KEYS[1]))
            if attempts >= 5 then redis.call('DEL', KEYS[1], KEYS[2]) end
            return 0
            """, Long.class);

    private final DenSsoPolicy ssoPolicy;
    private final DenUserDao users;
    private final StringRedisTemplate redis;
    private final JavaMailSender mail;
    private final Environment environment;

    /** 仅为有效账号发送，未知邮箱返回相同受理文案。开发模拟不宣称已发信。 */
    public String sendOtp(String email) {
        String address = normalizeEmail(email);
        boolean deliver = requireAvailable();
        ssoPolicy.requireLocalLoginAllowed(address);
        String requestId = UUID.randomUUID().toString();
        String rateKey = RATE + address;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(rateKey, requestId, RATE_TTL))) {
            throw DenApiException.tooManyRequests("otp_rate_limited", "验证码申请过于频繁，请 60 秒后再试");
        }
        redis.delete(List.of(CODE + address, FAILURES + address));
        if (users.exists(new LambdaQueryWrapper<DenUserEntity>().eq(DenUserEntity::getEmail, address)
                .eq(DenUserEntity::getStatus, "active"))) {
            String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            if (deliver) deliverCode(address, code);
            Long activated = redis.execute(ACTIVATE, List.of(rateKey, CODE + address, FAILURES + address), requestId, code);
            if (!Long.valueOf(1).equals(activated)) throw deliveryFailed();
        }
        return deliver ? "如账号可用，请查收登录邮件" : "开发环境仅模拟验证码，不发送邮件";
    }

    /** 未显式开启时只允许本地模拟，生产、预发和未知环境均拒绝签发或验证。 */
    private boolean requireAvailable() {
        if (environment.getProperty("openwork.auth.otp-enabled", Boolean.class, false)) return true;
        if (environment.matchesProfiles("dev & !prod & !pre")) return false;
        throw new DenApiException(503, "otp_disabled", "未启用邮箱验证码登录，请使用其他方式登录");
    }

    /** 使用现有 Spring 邮件组件，不回传 SMTP 诊断信息或邮件正文。 */
    private void deliverCode(String address, String code) {
        String from = environment.getProperty("spring.mail.username");
        if (StringUtils.isBlank(from)) throw deliveryFailed();
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(address);
        message.setSubject("Haoz Work 登录验证码");
        message.setText("你的登录验证码是 " + code + "，5 分钟内有效。请勿转发。如非本人操作，请忽略本邮件。");
        try {
            mail.send(message);
        } catch (MailException invalid) {
            throw deliveryFailed();
        }
    }

    /** 投递失败后保留限频，防止邮件异常引起重复发送。 */
    private DenApiException deliveryFailed() {
        return new DenApiException(503, "otp_delivery_failed", "登录邮件暂时无法投递，请稍后重试");
    }

    /** 错误、过期、次数用尽及已消费统一拒绝。 */
    public void verifyAndConsume(String email, String otp) {
        String address = normalizeEmail(email);
        requireAvailable();
        ssoPolicy.requireLocalLoginAllowed(address);
        Long accepted = redis.execute(VERIFY, List.of(CODE + address, FAILURES + address), StringUtils.trimToEmpty(otp));
        if (!Long.valueOf(1).equals(accepted)) throw DenApiException.unauthorized("验证码无效或已过期");
    }

    /** 清理隔离测试的验证码和限频记录。 */
    public void clearState(String email) {
        String address = normalizeEmail(email);
        redis.delete(List.of(CODE + address, RATE + address, FAILURES + address));
    }

    /** 只接受单一邮箱地址，不允许显示名、地址组或换行。 */
    private String normalizeEmail(String email) {
        String normalized = StringUtils.trimToEmpty(email).toLowerCase(Locale.ROOT);
        try {
            InternetAddress address = new InternetAddress(normalized, true);
            if (normalized.length() <= 255 && !address.isGroup() && normalized.equals(address.getAddress())
                    && !StringUtils.containsAny(normalized, '\r', '\n')) return normalized;
        } catch (AddressException invalid) {
            throw DenApiException.badRequest("invalid_email", "请输入有效的工作邮箱");
        }
        throw DenApiException.badRequest("invalid_email", "请输入单个工作邮箱");
    }
}
