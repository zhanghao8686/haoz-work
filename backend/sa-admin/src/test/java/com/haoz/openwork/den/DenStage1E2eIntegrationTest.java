package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T4.4 阶段 1 客户端完整登录回跳、组织同步、策略与受管资源拉取闭环测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class DenStage1E2eIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenDesktopPolicyService policyService;

    @Autowired
    private DenManagedResourceService resourceService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldCompleteFullClientLoginHandoffPolicyAndResourceSyncFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "e2e-" + suffix + "@haoz.test";
        DenOrganizationEntity org = orgService.createOrganization("e2e-" + suffix, "端到端组织-" + suffix, 10, email, "E2E User", "Pass123456!", 1L);
        policyService.publishPolicy(org.getId(), true, false, Map.of("brandAppName", "Haoz Work"), "sys");
        resourceService.upsertResource(org.getId(), "plugin", "daily-standup", "站会插件", "1.0.0",
                Map.of("content", "昨日/今日/阻塞"), null, true, "sys");

        try {
            // 1. CORS 预检放行（供 client/apps/app Web 端跨域调用本地 Java 后端）
            mockMvc.perform(options("/v1/me")
                            .header("Origin", "http://localhost:5173")
                            .header("Access-Control-Request-Method", "GET")
                            .header("Access-Control-Request-Headers", "Authorization,x-openwork-org-id"))
                    .andExpect(status().isOk());

            // 2. 打开内置 /login 页面
            mockMvc.perform(get("/login").param("redirect_uri", "openwork://auth/callback"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("登录 Haoz Work")));

            // 3. 登录 -> 创建回跳码 -> 桌面端换取会话令牌
            String webLoginBody = mockMvc.perform(post("/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Pass123456!", "clientType", "web"))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String webToken = objectMapper.readTree(webLoginBody).get("token").asText();

            String grantBody = mockMvc.perform(post("/v1/auth/desktop-handoff/create")
                            .header("Authorization", "Bearer " + webToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("clientType", "desktop"))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String grant = objectMapper.readTree(grantBody).get("grant").asText();

            String exchangeBody = mockMvc.perform(post("/v1/auth/desktop-handoff/exchange")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("grant", grant))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connectEnabled").value(true))
                    .andReturn().getResponse().getContentAsString();
            JsonNode exchangeJson = objectMapper.readTree(exchangeBody);
            String desktopToken = exchangeJson.get("token").asText();

            // 4. 客户端启动全链路拉取：身份、组织、策略、资源、轻接口兜底（零 404/500）
            mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.user.email").value(email));

            mockMvc.perform(get("/v1/me/orgs").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.activeOrgId").value(org.getId()));

            mockMvc.perform(get("/v1/org").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organization.id").value(org.getId()));

            mockMvc.perform(get("/v1/me/desktop-config").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sandboxOnly").value(true))
                    .andExpect(jsonPath("$.allowCustomProviders").value(false))
                    .andExpect(jsonPath("$.brandAppName").value("Haoz Work"));

            mockMvc.perform(get("/v1/resources").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resources.prompts.length()").value(0))
                    .andExpect(jsonPath("$.resources.plugins.length()").value(1));

            mockMvc.perform(get("/v1/features").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/v1/me/activation").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/v1/org/inventory-revision").header("Authorization", "Bearer " + desktopToken))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/v1/diagnostics/desktop-startup")
                            .header("Authorization", "Bearer " + desktopToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNoContent());
        } finally {
            jdbcTemplate.update("DELETE FROM den.den_audit_log WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email = ?", email);
        }
    }
}
