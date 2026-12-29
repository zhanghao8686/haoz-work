package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenEmailOtpService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 使用测试邮件组件验证登录码投递、单次校验和失败处理。
 *
 * @author haoz
 * @date 2026-12-29
 */
@SpringBootTest(classes = AdminApplication.class, properties = {
        "openwork.auth.otp-enabled=true", "spring.mail.username=sender@example.invalid",
        "spring.mail.host=127.0.0.1"
})
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenOtpDeliveryTest {
    private static final String SEND = "/api/auth/email-otp/send-verification-otp";
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final String email = suffix + "@example.invalid";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private DenOrganizationFacade orgs;
    @Autowired private StringRedisTemplate redis;
    @Autowired private DenEmailOtpService otp;
    @MockitoBean private JavaMailSender sender;

    /** 每个用例只使用本次建立的合成成员。 */
    @BeforeEach
    void setup() {
        orgs.createOrganization("mail-" + suffix, "Mail", 3, email, "Tester", UUID.randomUUID().toString(), 1L);
    }

    /** 邮件只投递给本人，响应不包含验证码，并发校验只有一次成功。 */
    @Test
    void deliversOnlyOnceAndConsumesAtomically() throws Exception {
        var response = mvc.perform(post(SEND).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("如账号可用，请查收登录邮件"))
                .andReturn().getResponse();
        var delivered = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(delivered.capture());
        assertThat(delivered.getValue().getTo()).containsExactly(email);
        assertThat(delivered.getValue().getFrom()).isEqualTo("sender@example.invalid");
        String code = redis.opsForValue().get("openwork:den:otp:code:" + email);
        assertThat(code).matches("[0-9]{6}");
        assertThat(delivered.getValue().getText()).contains(code);
        assertThat(response.getContentAsString()).doesNotContain(code);
        var pool = Executors.newFixedThreadPool(6);
        try {
            var calls = IntStream.range(0, 6).mapToObj(i -> pool.submit(() -> {
                try {
                    otp.verifyAndConsume(email, code);
                    return 1;
                } catch (DenApiException rejected) {
                    assertThat(rejected.getHttpStatus()).isEqualTo(401);
                    return 0;
                }
            })).toList();
            int accepted = 0;
            for (Future<Integer> call : calls) accepted += call.get();
            assertThat(accepted).isOne();
        } finally {
            pool.shutdownNow();
        }
    }

    /** 上游报错时没有可用的验证码，诊断信息不能被客户端看到。 */
    @Test
    void failedDeliveryDoesNotIssueCode() throws Exception {
        doThrow(new MailSendException("internal-mail-error")).when(sender).send(any(SimpleMailMessage.class));
        var response = mvc.perform(post(SEND).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("otp_delivery_failed"))
                .andReturn().getResponse();
        assertThat(response.getContentAsString()).doesNotContain("internal-mail-error");
        assertThat(redis.hasKey("openwork:den:otp:code:" + email)).isFalse();
    }

    /** 未注册邮箱不得触发外发或生成可用的登录码。 */
    @Test
    void skipsUnknownAccount() throws Exception {
        String unknown = "other-" + email;
        mvc.perform(post(SEND).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", unknown))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").value("如账号可用，请查收登录邮件"));
        verifyNoInteractions(sender);
        assertThat(redis.hasKey("openwork:den:otp:code:" + unknown)).isFalse();
    }

    /** 错误次数用尽后，正确码也必须重新申请。 */
    @Test
    void limitsVerificationAttempts() {
        otp.sendOtp(email);
        String code = redis.opsForValue().get("openwork:den:otp:code:" + email);
        String wrong = "000000".equals(code) ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> otp.verifyAndConsume(email, wrong)).isInstanceOf(DenApiException.class);
        }
        assertThatThrownBy(() -> otp.verifyAndConsume(email, code)).isInstanceOf(DenApiException.class);
    }
}
