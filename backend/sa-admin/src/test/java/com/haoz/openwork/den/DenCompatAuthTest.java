package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.auth.service.DenEmailOtpService;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 客户端认证兼容接口（/api/auth/sign-out、/sign-in/email 与邮箱 OTP）集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenCompatAuthTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenEmailOtpService emailOtpService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    /** 普通密码和开发态验证码保持身份契约，错误码不得偶然与随机值相同。 */
    @Test
    void signInEmailSignOutAndEmailOtpFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "otp-" + suffix + "@haoz.work";
        organizationFacade.createOrganization(
                "compat-" + suffix, "Compat Org " + suffix, 10, email, "Otp User", "Pass123456!", 1L);

        try {
            // 1. /api/auth/sign-in/email 正常登录并签发 ow_ses_*
            MvcResult loginRes = mockMvc.perform(post("/api/auth/sign-in/email")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"password\":\"Pass123456!\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andReturn();
            String token = objectMapper.readTree(loginRes.getResponse().getContentAsString()).path("token").asText();
            assertThat(token).startsWith("ow_ses_");

            // 2. /api/auth/sign-out 吊销当前令牌后 /v1/me 立即返回 401
            mockMvc.perform(post("/api/auth/sign-out")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.message").value("已退出登录"));

            mockMvc.perform(get("/v1/me")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());

            // 3. 未携带令牌调用 /api/auth/sign-out 也返回 200（消除客户端退出登录 404）
            mockMvc.perform(post("/api/auth/sign-out"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));

            // 4. 发送邮箱 OTP + 60 秒限频返回 429
            emailOtpService.clearState(email);
            mockMvc.perform(post("/api/auth/email-otp/send-verification-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"type\":\"sign-in\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.message").value("开发环境仅模拟验证码，不发送邮件"));

            mockMvc.perform(post("/api/auth/email-otp/send-verification-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"type\":\"sign-in\"}"))
                    .andExpect(status().isTooManyRequests());

            String otp = stringRedisTemplate.opsForValue().get("openwork:den:otp:code:" + email);
            assertThat(otp).hasSize(6);
            String wrong = "000000".equals(otp) ? "111111" : "000000";
            // 5. 错误 OTP 返回 401；正确 OTP 登录成功并签发新会话令牌
            mockMvc.perform(post("/api/auth/email-otp/verify-email")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"otp\":\"" + wrong + "\"}"))
                    .andExpect(status().isUnauthorized());

            MvcResult otpRes = mockMvc.perform(post("/api/auth/email-otp/verify-email")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"otp\":\"" + otp + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andReturn();
            JsonNode otpRoot = objectMapper.readTree(otpRes.getResponse().getContentAsString());
            assertThat(otpRoot.path("token").asText()).startsWith("ow_ses_");
        } finally {
            emailOtpService.clearState(email);
        }
    }
}
