package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.security.McpJwtService;
import com.haoz.openwork.den.module.audit.domain.entity.DenAuditLogEntity;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T4.2 受管资源（Skills/Plugins/MCP/Prompts）、短时 MCP JWT 与审计日志测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class DenManagedResourceAndAuditTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenAuditLogService auditLogService;

    @Autowired
    private McpJwtService mcpJwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 审计必须按条件先过滤再限制条数，不能让未知扩展字段随摘要返回。 */
    @Test
    @org.springframework.transaction.annotation.Transactional
    void auditFiltersBeforeLimitAndHidesContent() throws Exception {
        String id = UUID.randomUUID().toString();
        String org = orgService.createOrganization(id, "审计验证", 5, id + "@example.test", "测试",
                UUID.randomUUID().toString(), 1L).getId();
        String run = "trn_" + id.substring(0, 26);
        auditLogService.record(org, "operator", "kb.turn.completed", "kb_turn", run,
                Map.of("traceId", run, "result", "answered", "question", "SENSITIVE-MARK", "quote", "PRIVATE-MARK"));
        auditLogService.record(org, "operator", "kb.turn.accepted", "kb_turn", "trn_other", Map.of("result", "accepted"));
        String token = cn.dev33.satoken.stp.StpUtil.createLoginSession("1:1");
        String path = "/admin/openwork/den/org/" + org + "/audit-logs";
        try {
            jdbcTemplate.update("delete from smart_admin.t_role_menu where role_id=1 and menu_id in (9600,9203)");
            mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(jsonPath("$.ok").value(false));
            jdbcTemplate.update("insert into smart_admin.t_role_menu(role_id,menu_id) values(1,9600)");
            String found = mockMvc.perform(get(path).header("Authorization", "Bearer " + token).param("turnId", run)
                            .param("limit", "1").param("result", "answered").param("action", "kb.turn.completed"))
                    .andExpect(jsonPath("$.data[0].targetId").value(run)).andReturn().getResponse().getContentAsString();
            assertFalse(found.contains("SENSITIVE-MARK") || found.contains("PRIVATE-MARK"));
            for (var invalid : List.of("target", "action", "result", "turnId")) {
                mockMvc.perform(get(path).header("Authorization", "Bearer " + token).param(invalid, "missing"))
                        .andExpect(jsonPath("$.data.length()").value(0));
            }
            mockMvc.perform(get(path).header("Authorization", "Bearer " + token).param("to", "2000-01-01"))
                    .andExpect(jsonPath("$.data.length()").value(0));
        } finally {
            cn.dev33.satoken.stp.StpUtil.logoutByTokenValue(token);
        }
    }

    @Test
    void shouldIsolateResourcesHideSecretsMintValidMcpJwtAndRecordAuditLogs() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "res-a-" + suffix + "@haoz.test";
        String emailB = "res-b-" + suffix + "@haoz.test";
        String secretPlain = "sk-top-secret-" + suffix;

        DenOrganizationEntity orgA = orgService.createOrganization("res-a-" + suffix, "资源组织A-" + suffix, 5, emailA, "AdminA", "Pass123456!", 1L);
        DenOrganizationEntity orgB = orgService.createOrganization("res-b-" + suffix, "资源组织B-" + suffix, 5, emailB, "AdminB", "Pass123456!", 1L);

        try {
            String tokenA = loginAndGetToken(emailA, "Pass123456!");
            String tokenB = loginAndGetToken(emailB, "Pass123456!");

            // 1. 组织 A 创建启用中的 plugin（带凭据）、prompt 和停用中的 skill
            String pluginResp = mockMvc.perform(post("/v1/org/resources")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "resourceType", "plugin",
                                    "resourceKey", "corp-search",
                                    "name", "企业检索插件",
                                    "version", "1.2.0",
                                    "payload", Map.of("endpoint", "https://search.internal"),
                                    "secret", secretPlain,
                                    "enabled", true))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasSecret").value(true))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(pluginResp.contains(secretPlain), "创建响应绝不能包含明文密钥");
            String pluginId = objectMapper.readTree(pluginResp).get("id").asText();

            mockMvc.perform(post("/v1/org/resources")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "resourceType", "prompt",
                                    "resourceKey", "weekly-report",
                                    "name", "周报模板",
                                    "payload", Map.of("content", "请按要点总结本周进展"),
                                    "enabled", true))))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/v1/org/resources")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "resourceType", "skill",
                                    "resourceKey", "disabled-skill",
                                    "name", "已停用技能",
                                    "enabled", false))))
                    .andExpect(status().isOk());

            // 2. 组织 A 拉取 /v1/resources：只返回启用项，零明文，符合 normalizeDenResourceSnapshot
            String snapA = mockMvc.perform(get("/v1/resources")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organizationId").value(orgA.getId()))
                    .andExpect(jsonPath("$.orgMemberId").isNotEmpty())
                    .andExpect(jsonPath("$.resources.plugins.length()").value(1))
                    .andExpect(jsonPath("$.resources.prompts.length()").value(1))
                    .andExpect(jsonPath("$.resources.skills.length()").value(0))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(snapA.contains(secretPlain), "资源快照绝不能包含明文密钥");
            assertFalse(snapA.contains("\"payload\""), "旧组织的分组和兼容平铺清单也不能下发配置正文");

            // 3. /v1/plugins/{id}/resolved 与 /v1/me/prompts
            String resolved = mockMvc.perform(get("/v1/plugins/" + pluginId + "/resolved")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resourceKey").value("corp-search"))
                    .andExpect(jsonPath("$.hasSecret").value(true))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(resolved.contains(secretPlain));

            mockMvc.perform(get("/v1/me/prompts")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.prompts.length()").value(1))
                    .andExpect(jsonPath("$.prompts[0].resourceKey").value("weekly-report"));

            // 4. 组织 B 完全隔离（看不到组织 A 的资源，且解析组织 A 的插件返回 404）
            mockMvc.perform(get("/v1/resources")
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resources.plugins.length()").value(0))
                    .andExpect(jsonPath("$.resources.prompts.length()").value(0));

            mockMvc.perform(get("/v1/plugins/" + pluginId + "/resolved")
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isNotFound());

            // 5. POST /v1/mcp/token 签发 15 分钟签名 JWT，可验签、篡改/过期被拒
            mockMvc.perform(post("/v1/mcp/token")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("scopes", List.of("mcp:read", "mcp:write")))))
                    .andExpect(status().isForbidden());
            String mcpResp = mockMvc.perform(post("/v1/mcp/token")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.scopes.length()").value(1))
                    .andExpect(jsonPath("$.scopes[0]").value("mcp:read"))
                    .andExpect(jsonPath("$.organizationId").value(orgA.getId()))
                    .andExpect(jsonPath("$.resource").value("urn:haoz-work:mcp:" + orgA.getId()))
                    .andExpect(jsonPath("$.expiresAt").isNotEmpty())
                    .andReturn().getResponse().getContentAsString();
            String jwt = objectMapper.readTree(mcpResp).get("token").asText();
            Map<String, Object> claims = mcpJwtService.verify(jwt);
            assertEquals(orgA.getId(), claims.get("org"));
            assertThrows(DenApiException.class, () -> mcpJwtService.verify(jwt + "tampered"));
            McpJwtService.MintedToken expired = mcpJwtService.mint("usr_x", orgA.getId(), List.of("mcp:read"), -5);
            assertThrows(DenApiException.class, () -> mcpJwtService.verify(expired.token()));

            // 6. 审计日志落库校验（3 次 resource.create）
            List<DenAuditLogEntity> logs = auditLogService.listRecent(orgA.getId(), 10);
            assertTrue(logs.size() >= 3);
            assertTrue(logs.stream().anyMatch(l -> "resource.create".equals(l.getAction()) && "plugin".equals(l.getTargetType())));
        } finally {
            jdbcTemplate.update("DELETE FROM den.den_audit_log WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?)", emailA, emailB);
        }
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(body);
        return json.get("token").asText();
    }
}
