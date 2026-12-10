package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T4.3 二期禁用接口（501）与客户端启动轻接口兜底测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class DenCompatContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldReturn501ForPhase2AndValidResponsesForClientStartupEndpoints() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "compat-" + suffix + "@haoz.test";
        DenOrganizationEntity org = orgService.createOrganization("compat-" + suffix, "兼容测试组织-" + suffix, 5, email, "Admin", "Pass123456!", 1L);

        try {
            String body = mockMvc.perform(post("/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Pass123456!"))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode json = objectMapper.readTree(body);
            String token = json.get("token").asText();

            // 1. 二期禁用接口返回 501 + feature_disabled
            mockMvc.perform(get("/v1/cloud/instance").header("Authorization", "Bearer " + token))
                    .andExpect(status().isNotImplemented())
                    .andExpect(jsonPath("$.code").value("feature_disabled"));

            mockMvc.perform(get("/v1/cloud-automations").header("Authorization", "Bearer " + token))
                    .andExpect(status().isNotImplemented())
                    .andExpect(jsonPath("$.code").value("feature_disabled"));

            // 2. 客户端启动轻接口返回合法 JSON 或 204（零 404/500）
            mockMvc.perform(get("/v1/features").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.features.cloudWorkers").value(false))
                    .andExpect(jsonPath("$.features.llmGateway").value(true));

            mockMvc.perform(get("/v1/me/activation").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.activated").value(true))
                    .andExpect(jsonPath("$.organizationId").value(org.getId()));

            mockMvc.perform(get("/v1/org/inventory-revision").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").isNotEmpty());

            mockMvc.perform(get("/v1/resolved-plugins").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.plugins").isArray());

            mockMvc.perform(get("/v1/mcp-connections").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections").isArray());

            mockMvc.perform(get("/v1/marketplaces").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.marketplaces").isArray());

            mockMvc.perform(post("/v1/diagnostics/desktop-startup")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isNoContent());

            mockMvc.perform(post("/v1/org/feature-usage")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isNoContent());
        } finally {
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email = ?", email);
        }
    }
}
