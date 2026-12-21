package com.haoz.openwork.den;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.dao.DenDesktopHandoffCodeDao;
import com.haoz.openwork.den.module.auth.domain.entity.DenDesktopHandoffCodeEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import jakarta.annotation.Resource;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * T3.3b 桌面回跳换码（原子防重放/过期校验）与内置 /login 页面测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class DenDesktopHandoffTest {

    @Resource
    private MockMvc mockMvc;

    @Resource
    private ObjectMapper objectMapper;

    @Resource
    private DenOrganizationFacade organizationFacade;

    @Resource
    private DenDesktopHandoffCodeDao handoffCodeDao;

    /** 登录页只接受注册的桌面协议或本机回跳，不能向不可信目标发送授权码。 */
    @Test
    void shouldLimitLoginToRegisteredReturnTargets() throws Exception {
        mockMvc.perform(get("/login").param("desktopAuth", "1").param("desktopScheme", "openwork"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("复制登录码")))
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(get("/login").param("webAuthReturn", "http://127.0.0.1:8080"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/login").param("desktopAuth", "1").param("desktopScheme", "haoz-work"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("window.location.origin")));
        mockMvc.perform(get("/login").param("desktopAuth", "1").param("desktopScheme", "haozwork"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/login").param("desktopAuth", "1").param("desktopScheme", "unregistered"))
                .andExpect(status().isBadRequest());
        for (String target : new String[]{"http://localhost.example.test", "http://localhost@other.test",
                "http://127.0.0.10", "openwork://unregistered", "http://localhost:99999",
                "openwork://den-auth?grant=duplicate", "haoz-work://den-auth?denBaseUrl=https://other.test"}) {
            mockMvc.perform(get("/login").param("webAuthReturn", target))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/login").param("redirect_uri", "openwork://den-auth", "http://example.test"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldExchangeOnceRejectReplayAndValidateRedirectScheme() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "handoff-" + suffix + "@test.local";

        DenOrganizationEntity org = organizationFacade.createOrganization(
                "hnd-" + suffix, "Handoff Org", 10, email, "Handoff User", "Pass1234!", 1L);

        // 1. Web 端登录拿到会话 Token
        MvcResult loginRes = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Pass1234!", "clientType", "web"))))
                .andExpect(status().isOk())
                .andReturn();
        String webToken = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("token").asText();

        // 2. 创建桌面回跳 grant
        MvcResult createRes = mockMvc.perform(post("/v1/auth/desktop-handoff/create")
                        .header("Authorization", "Bearer " + webToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("clientType", "desktop"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grant").isString())
                .andReturn();
        String grant = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("grant").asText();

        // 3. 桌面端使用 grant 换取长期 Token
        MvcResult exRes = mockMvc.perform(post("/v1/auth/desktop-handoff/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("grant", grant))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.organization.id").value(org.getId()))
                .andExpect(jsonPath("$.connectEnabled").value(true))
                .andReturn();
        JsonNode exJson = objectMapper.readTree(exRes.getResponse().getContentAsString());
        String desktopToken = exJson.get("token").asText();
        assertTrue(desktopToken.startsWith("ow_ses_"));

        // 新桌面 Token 可直接访问 /v1/me
        mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + desktopToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email));

        // 4. 同一 grant 第二次消费必须返回 401（防重放）
        mockMvc.perform(post("/v1/auth/desktop-handoff/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("grant", grant))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_handoff_grant"));

        // 5. 模拟过期 grant 必须返回 401
        MvcResult createRes2 = mockMvc.perform(post("/v1/auth/desktop-handoff/create")
                        .header("Authorization", "Bearer " + webToken))
                .andExpect(status().isOk())
                .andReturn();
        String expiredGrant = objectMapper.readTree(createRes2.getResponse().getContentAsString()).get("grant").asText();
        handoffCodeDao.update(null, new LambdaUpdateWrapper<DenDesktopHandoffCodeEntity>()
                .eq(DenDesktopHandoffCodeEntity::getCodeHash, TokenHashUtil.sha256Hex(expiredGrant))
                .set(DenDesktopHandoffCodeEntity::getExpiresAt, LocalDateTime.now().minusSeconds(10)));

        mockMvc.perform(post("/v1/auth/desktop-handoff/exchange")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("grant", expiredGrant))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("invalid_handoff_grant"));

        // 6. 内置 /login 页面白名单放行与非法回跳拦截
        mockMvc.perform(get("/login").param("redirect_uri", "openwork://auth/callback"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("登录 Haoz Work")));

        mockMvc.perform(get("/login").param("redirect_uri", "javascript:alert(1)"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_redirect_uri"));

        mockMvc.perform(get("/login").param("redirect_uri", "https://evil.example.com/steal"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_redirect_uri"));
    }
}
