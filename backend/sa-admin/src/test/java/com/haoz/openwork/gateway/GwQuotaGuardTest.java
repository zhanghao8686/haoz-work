package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T6.2 网关实时鉴权（401）、RPM 限流与日/月额度拦截（429 且零请求发往上游）测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class GwQuotaGuardTest {

    @Autowired
    private MockMvc mockMvc;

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
    void shouldRejectInvalidKeyWith401AndBlockRpmOrQuotaWith429WithoutCallingUpstream() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String orgId = "org_quota_" + suffix;
        String userId = "usr_quota_" + suffix;

        AtomicInteger upstreamCalls = new AtomicInteger(0);
        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/chat/completions", exchange -> {
            upstreamCalls.incrementAndGet();
            byte[] resp = "{\"id\":\"cmpl-1\",\"choices\":[{\"message\":{\"content\":\"ok\"}}],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":5}}"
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
            pForm.setName("Quota Mock OpenAI");
            pForm.setProtocolFamily("openai");
            pForm.setBaseUrl("http://127.0.0.1:" + port);
            pForm.setApiKey("sk-mock-" + suffix);
            GwUpstreamProviderVO provider = catalogService.createProvider(orgId, pForm);

            GwModelCatalogForm mForm = new GwModelCatalogForm();
            mForm.setProviderId(provider.getId());
            mForm.setGatewayModelId("gwm_test");
            mForm.setUpstreamModelName("gpt-4o-mini");
            mForm.setDisplayName("Test Model");
            catalogService.addModel(orgId, mForm);

            GwIssuedKeyVO key = apiKeyService.issueKey(orgId, userId, null);
            String payload = objectMapper.writeValueAsString(Map.of(
                    "model", "gwm_test",
                    "stream", false,
                    "messages", List.of(Map.of("role", "user", "content", "hello"))));

            // 1. 无效密钥返回 401，上游收到 0 次请求
            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer ow_gw_invalid_key")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isUnauthorized());
            assertEquals(0, upstreamCalls.get());

            // 2. 配置组织默认 RPM=10，成员专属 RPM=1、日 Token 上限=100（成员策略优先）
            GwQuotaPolicyForm orgDefault = new GwQuotaPolicyForm();
            orgDefault.setRpmLimit(10);
            orgDefault.setDailyTokenLimit(10000L);
            quotaGuardService.upsertPolicy(orgId, "org_default", null, orgDefault);

            GwQuotaPolicyForm memberPolicy = new GwQuotaPolicyForm();
            memberPolicy.setRpmLimit(1);
            memberPolicy.setDailyTokenLimit(100L);
            quotaGuardService.upsertPolicy(orgId, "member", userId, memberPolicy);

            // 第 1 次放行（RPM=1）
            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + key.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isOk());
            assertEquals(1, upstreamCalls.get());

            // 第 2 次触发 RPM=1 -> 429 且上游未收到请求
            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + key.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("rate_limit_exceeded"));
            assertEquals(1, upstreamCalls.get());

            // 3. 调高 RPM 并模拟当日 Token 用满 -> 429 daily_token_limit_exceeded 且上游未收到请求
            memberPolicy.setRpmLimit(60);
            quotaGuardService.upsertPolicy(orgId, "member", userId, memberPolicy);
            quotaGuardService.addUsageCounters(orgId, userId, 100L, BigDecimal.ZERO);

            mockMvc.perform(post("/api/v1/providers/" + provider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + key.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("daily_token_limit_exceeded"));
            assertEquals(1, upstreamCalls.get());
        } finally {
            quotaGuardService.resetMemberCounters(orgId, userId);
            mockUpstream.stop(0);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_limit_policy WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_api_key WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id = ?", orgId);
        }
    }
}
