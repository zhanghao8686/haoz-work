package com.haoz.openwork;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.haoz.openwork.gateway.module.quota.domain.form.GwQuotaPolicyForm;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T7.3 全链路端到端商用闭环验收测试（覆盖 4 大企业商用核心场景）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class, properties = "openwork.gateway.max-billable-tokens=100")
@AutoConfigureMockMvc
class CommercialClosedLoopAcceptanceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenDesktopPolicyService policyService;

    @Autowired
    private DenManagedResourceService resourceService;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Autowired
    private GwQuotaGuardService quotaGuardService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldPassAllFourEnterpriseCommercialScenariosEndToEnd() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerAEmail = "e2e-owner-a-" + suffix + "@corp-a.test";
        String memberAEmail = "e2e-mem-a-" + suffix + "@corp-a.test";
        String ownerBEmail = "e2e-owner-b-" + suffix + "@corp-b.test";

        AtomicInteger upstreamCalls = new AtomicInteger(0);
        HttpServer mockLlm = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockLlm.createContext("/chat/completions", exchange -> {
            upstreamCalls.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("data: {\"id\":\"cmpl-e2e\",\"choices\":[{\"delta\":{\"content\":\"你好，这是企业网关流式回复\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write("data: {\"id\":\"cmpl-e2e\",\"choices\":[{\"delta\":{}}],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":40}}\n\n".getBytes(StandardCharsets.UTF_8));
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        });
        mockLlm.start();
        int port = mockLlm.getAddress().getPort();

        DenOrganizationEntity orgA = orgService.createOrganization("corp-a-" + suffix, "企业A-" + suffix, 20, ownerAEmail, "OwnerA", "Pass123456!", 1L);
        String invA = orgService.inviteMember(orgA.getId(), memberAEmail, "member", "owner");
        DenOrganizationMemberEntity memberA = orgService.acceptInvite(invA, "MemberA", "Pass123456!");
        DenOrganizationEntity orgB = orgService.createOrganization("corp-b-" + suffix, "企业B-" + suffix, 20, ownerBEmail, "OwnerB", "Pass123456!", 1L);

        try {
            // 管理员为组织 A 配置桌面安全策略、受管资源、上游模型商与每日 100 Token 限额
            policyService.publishPolicy(orgA.getId(), true, false, Map.of("brandAppName", "Haoz Work Corp A"), "sys");
            resourceService.upsertResource(orgA.getId(), "plugin", "code-review", "代码审查插件", "1.0.0",
                    Map.of("content", "请从安全与性能维度审查代码"), null, true, "sys");

            GwProviderCreateForm pFormA = new GwProviderCreateForm();
            pFormA.setName("Corp A OpenAI");
            pFormA.setProtocolFamily("openai");
            pFormA.setBaseUrl("http://127.0.0.1:" + port);
            pFormA.setApiKey("sk-corp-a-secret-" + suffix);
            GwUpstreamProviderVO providerA = catalogService.createProvider(orgA.getId(), pFormA);

            GwModelCatalogForm mFormA = new GwModelCatalogForm();
            mFormA.setProviderId(providerA.getId());
            mFormA.setGatewayModelId("gwm_corp_gpt4o");
            mFormA.setUpstreamModelName("gpt-4o");
            mFormA.setDisplayName("Corp GPT-4o");
            mFormA.setInputPricePerMillion(new BigDecimal("2.000000"));
            mFormA.setOutputPricePerMillion(new BigDecimal("8.000000"));
            mFormA.setIsDefault(true);
            catalogService.addModel(orgA.getId(), mFormA);

            GwQuotaPolicyForm limitA = new GwQuotaPolicyForm();
            limitA.setDailyTokenLimit(100L);
            limitA.setRpmLimit(60);
            quotaGuardService.upsertPolicy(orgA.getId(), "org_default", null, limitA);

            // ========== 场景 1：组织 A 成员通过内置 /login + haoz-work:// 回跳换码登录并同步策略/资源/模型 ==========
            mockMvc.perform(get("/login").param("redirect_uri", "haoz-work://auth/callback"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("登录 Haoz Work")));

            String memberAWebToken = login(memberAEmail, "Pass123456!");
            String grantResp = mockMvc.perform(post("/v1/auth/desktop-handoff/create")
                            .header("Authorization", "Bearer " + memberAWebToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"clientType\":\"desktop\"}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String grant = objectMapper.readTree(grantResp).get("grant").asText();

            String exchangeResp = mockMvc.perform(post("/v1/auth/desktop-handoff/exchange")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("grant", grant))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String memberADesktopToken = objectMapper.readTree(exchangeResp).get("token").asText();

            mockMvc.perform(get("/v1/me/desktop-config").header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sandboxOnly").value(true))
                    .andExpect(jsonPath("$.allowCustomProviders").value(false))
                    .andExpect(jsonPath("$.brandAppName").value("Haoz Work Corp A"));

            mockMvc.perform(get("/v1/resources").header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resources.prompts.length()").value(0))
                    .andExpect(jsonPath("$.resources.plugins.length()").value(1));

            mockMvc.perform(get("/v1/inference-providers?scope=usable").header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.providers[0].models[0].gatewayModelId").value("gwm_corp_gpt4o"));

            // ========== 场景 2：零个人 API Key，签发 ow_gw_* 并通过自研网关完成流式对话与异步计量 ==========
            String connectResp = mockMvc.perform(get("/v1/llm-providers/" + providerA.getId() + "/connect")
                            .header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String memberAGwKey = objectMapper.readTree(connectResp).get("apiKey").asText();
            assertTrue(memberAGwKey.startsWith("ow_gw_"));

            String chatBody = objectMapper.writeValueAsString(Map.of(
                    "model", "gwm_corp_gpt4o",
                    "stream", true,
                    "messages", List.of(Map.of("role", "user", "content", "你好"))));

            MvcResult asyncRes = mockMvc.perform(post("/api/v1/providers/" + providerA.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + memberAGwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatBody))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            String streamText = mockMvc.perform(asyncDispatch(asyncRes))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(streamText.contains("企业网关流式回复"));
            assertEquals(1, upstreamCalls.get());

            // 等待异步计量落库并核对前后台用量一致（60 + 40 = 100 tokens）
            long deadline = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < deadline) {
                if (quotaGuardService.getCurrentCounters(orgA.getId(), memberA.getUserId()).dailyTokens() >= 100) {
                    break;
                }
                Thread.sleep(50);
            }

            mockMvc.perform(get("/v1/gateway/usage/me?days=7").header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalRequests").value(1))
                    .andExpect(jsonPath("$.totalTokens").value(100));

            mockMvc.perform(get("/v1/gateway/usage-limits/me").header("Authorization", "Bearer " + memberADesktopToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dailyTokensUsed").value(100))
                    .andExpect(jsonPath("$.blocked").value(true));

            // ========== 场景 3：触发 429 拦截 -> 提交提额申请 -> 管理员审批通过 -> 恢复流式对话 ==========
            mockMvc.perform(post("/api/v1/providers/" + providerA.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + memberAGwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatBody))
                    .andExpect(status().isTooManyRequests());
            assertEquals(1, upstreamCalls.get(), "429 拦截时绝不能转发给上游");

            String resetReqResp = mockMvc.perform(post("/v1/gateway/usage-limit-reset-requests")
                            .header("Authorization", "Bearer " + memberADesktopToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"商用验收申请提额\"}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String resetReqId = objectMapper.readTree(resetReqResp).get("id").asText();

            String ownerAToken = login(ownerAEmail, "Pass123456!");
            mockMvc.perform(post("/v1/gateway/usage-limit-reset-requests/" + resetReqId + "/review")
                            .header("Authorization", "Bearer " + ownerAToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"approved\":true,\"reviewNote\":\"批准\",\"newDailyTokenLimit\":500}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("approved"));

            MvcResult resumedAsync = mockMvc.perform(post("/api/v1/providers/" + providerA.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + memberAGwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatBody))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            mockMvc.perform(asyncDispatch(resumedAsync)).andExpect(status().isOk());
            assertEquals(2, upstreamCalls.get());

            // ========== 场景 4：组织 B 跨租户完全隔离验证 ==========
            String ownerBToken = login(ownerBEmail, "Pass123456!");
            mockMvc.perform(get("/v1/me/desktop-config").header("Authorization", "Bearer " + ownerBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.brandAppName").doesNotExist());

            mockMvc.perform(get("/v1/resources").header("Authorization", "Bearer " + ownerBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resources.prompts.length()").value(0))
                    .andExpect(jsonPath("$.resources.plugins.length()").value(0));

            mockMvc.perform(get("/v1/inference-providers?scope=usable").header("Authorization", "Bearer " + ownerBToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.providers.length()").value(0));

            mockMvc.perform(get("/v1/llm-providers/" + providerA.getId() + "/connect").header("Authorization", "Bearer " + ownerBToken))
                    .andExpect(status().isNotFound());

            GwIssuedKeyVO orgBKey = apiKeyService.issueKey(orgB.getId(), "usr_b_iso", null);
            mockMvc.perform(post("/api/v1/providers/" + providerA.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + orgBKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(chatBody))
                    .andExpect(status().isNotFound());
            assertEquals(2, upstreamCalls.get());
        } finally {
            quotaGuardService.resetMemberCounters(orgA.getId(), memberA.getUserId());
            mockLlm.stop(0);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_reset_request WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_log WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_limit_policy WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_api_key WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_audit_log WHERE organization_id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?, ?)", ownerAEmail, memberAEmail, ownerBEmail);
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
