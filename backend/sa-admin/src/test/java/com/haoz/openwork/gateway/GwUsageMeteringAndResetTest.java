package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.haoz.openwork.gateway.module.proxy.service.GwUsageRecorder;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.usage.service.GwUsageMeteringService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T6.3 异步幂等计量防重、客户端用量查询与“超额 429 → 提交提额申请 → 审批通过 → 恢复放行”全闭环测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class, properties = "openwork.gateway.max-billable-tokens=100")
@AutoConfigureMockMvc
class GwUsageMeteringAndResetTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Autowired
    private GwQuotaGuardService quotaGuardService;

    @Autowired
    private GwUsageMeteringService meteringService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 内部调用不伪造外部 Key；现有用量报表仍应计入这次尝试。 */
    @Test
    @org.springframework.transaction.annotation.Transactional
    void separatesInternalUsageFromExternalKeys() {
        String id = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO gateway.gw_usage_log(request_id,organization_id,user_id,provider_id,
                  gateway_model_id,upstream_model_name,http_status,usage_purpose,turn_id,prompt_tokens)
                VALUES (?, ?, 'member', 'provider', 'alias', 'model', 200, 'embedding', ?, 7)
                """, id, id, id);
        assertEquals(7L, meteringService.getOrgUsageSummary(id, 1).getTotalTokens());
        assertEquals("unverified", jdbcTemplate.queryForObject(
                "SELECT cost_state FROM gateway.gw_usage_log WHERE request_id=?", String.class, id));
        assertThrows(IllegalArgumentException.class, () -> meteringService.recordSync(new GwUsageRecorder.UsageEvent(
                UUID.randomUUID().toString(), id, "member", null, "provider", "alias", "model", 200,
                1, 1, 0, BigDecimal.ONE, BigDecimal.ONE, 1, 1)));
    }

    @Test
    void shouldEnforceIdempotentMeteringAndCompleteQuotaResetApprovalLoop() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "usage-owner-" + suffix + "@haoz.test";
        String memberEmail = "usage-mem-" + suffix + "@haoz.test";

        DenOrganizationEntity org = orgService.createOrganization("usage-" + suffix, "计量组织-" + suffix, 10, ownerEmail, "Owner", "Pass123456!", 1L);
        String inv = orgService.inviteMember(org.getId(), memberEmail, "member", "owner");
        DenOrganizationMemberEntity member = orgService.acceptInvite(inv, "Member", "Pass123456!");

        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/chat/completions", exchange -> {
            byte[] resp = "{\"id\":\"cmpl-1\",\"choices\":[{\"message\":{\"content\":\"done\"}}],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":40}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockUpstream.start();
        int port = mockUpstream.getAddress().getPort();

        try {
            GwProviderCreateForm pForm = new GwProviderCreateForm();
            pForm.setName("Metering OpenAI");
            pForm.setProtocolFamily("openai");
            pForm.setBaseUrl("http://127.0.0.1:" + port);
            pForm.setApiKey("sk-meter-" + suffix);
            GwUpstreamProviderVO provider = catalogService.createProvider(org.getId(), pForm);

            GwModelCatalogForm mForm = new GwModelCatalogForm();
            mForm.setProviderId(provider.getId());
            mForm.setGatewayModelId("gwm_meter");
            mForm.setUpstreamModelName("gpt-4o-mini");
            mForm.setDisplayName("Meter Model");
            mForm.setInputPricePerMillion(new BigDecimal("1.000000"));
            mForm.setOutputPricePerMillion(new BigDecimal("2.000000"));
            catalogService.addModel(org.getId(), mForm);

            GwIssuedKeyVO gwKey = apiKeyService.issueKey(org.getId(), member.getUserId(), provider.getId());

            // 设置成员每日 Token 上限 = 100
            GwQuotaPolicyForm quota = new GwQuotaPolicyForm();
            quota.setDailyTokenLimit(100L);
            quota.setRpmLimit(60);
            quotaGuardService.upsertPolicy(org.getId(), "member", member.getUserId(), quota);

            // 1. 验证幂等计量：同一 requestId 连续投递 2 次，仅第 1 次记账（100 tokens），不重复记账
            GwUsageRecorder.UsageEvent dupEvent = new GwUsageRecorder.UsageEvent(
                    "req_idemp_" + suffix, org.getId(), member.getUserId(), gwKey.getId(),
                    provider.getId(), "gwm_meter", "gpt-4o-mini", 200,
                    60, 40, 0, new BigDecimal("1.000000"), new BigDecimal("2.000000"), 120, 30);
            assertTrue(meteringService.recordSync(dupEvent));
            assertFalse(meteringService.recordSync(dupEvent));

            String ownerToken = login(ownerEmail, "Pass123456!");
            String memberToken = login(memberEmail, "Pass123456!");

            // 2. 客户端查询个人用量汇总与额度状态：总 Token=100、blocked=true
            mockMvc.perform(get("/v1/gateway/usage/me?days=7")
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalRequests").value(1))
                    .andExpect(jsonPath("$.totalTokens").value(100));

            mockMvc.perform(get("/v1/gateway/usage-limits/me")
                            .header("Authorization", "Bearer " + memberToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dailyTokensUsed").value(100))
                    .andExpect(jsonPath("$.blocked").value(true));

            // 3. 再次发起推理请求 -> 被 429 拦截
            String chatPayload = objectMapper.writeValueAsString(Map.of(
                    "model", "gwm_meter", "stream", false,
                    "messages", List.of(Map.of("role", "user", "content", "hi"))));
            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + gwKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatPayload))
                    .andExpect(status().isTooManyRequests());

            // 4. 员工提交提额/重置申请
            String resetResp = mockMvc.perform(post("/v1/gateway/usage-limit-reset-requests")
                            .header("Authorization", "Bearer " + memberToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("reason", "项目冲刺需要更多额度"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("pending"))
                    .andReturn().getResponse().getContentAsString();
            String resetReqId = objectMapper.readTree(resetResp).get("id").asText();

            // 5. 组织管理员审批通过并调高限额至 500 -> 清零计数并恢复放行
            mockMvc.perform(post("/v1/gateway/usage-limit-reset-requests/" + resetReqId + "/review")
                            .header("Authorization", "Bearer " + ownerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "approved", true,
                                    "reviewNote", "同意提额",
                                    "newDailyTokenLimit", 500))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("approved"));

            // 6. 员工再次发起推理请求 -> 恢复放行（200 OK）
            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + gwKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatPayload))
                    .andExpect(status().isOk());
        } finally {
            quotaGuardService.resetMemberCounters(org.getId(), member.getUserId());
            mockUpstream.stop(0);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_reset_request WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_log WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_limit_policy WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_api_key WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?)", ownerEmail, memberEmail);
        }
    }

    private String login(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(body);
        return json.get("token").asText();
    }
}
