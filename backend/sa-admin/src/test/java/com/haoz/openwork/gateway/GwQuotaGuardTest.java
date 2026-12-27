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
import com.haoz.openwork.gateway.module.proxy.service.GwUsageRecorder;
import com.haoz.openwork.gateway.module.usage.dao.GwUsageLogDao;
import com.haoz.openwork.gateway.module.usage.service.GwUsageMeteringService;
import com.haoz.openwork.common.exception.DenApiException;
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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T6.2 网关实时鉴权（401）、RPM 限流与日/月额度拦截（429 且零请求发往上游）测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class, properties = "openwork.gateway.max-billable-tokens=100")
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

    @Autowired
    private GwUsageMeteringService metering;

    @Autowired
    private GwUsageLogDao usageLogDao;

    /** 即使跨月，未决请求也占用预算，错误用途的回执不能冲销。 */
    @Test
    void keepsPendingBudgetAcrossMonthsAndRejectsMismatchedReceipts() {
        String org = UUID.randomUUID().toString();
        try {
            var attempt = attempt(org, null);
            assertTrue(metering.reserve(attempt));
            assertFalse(metering.reserve(attempt));
            var invalid = new GwUsageRecorder.Attempt(attempt.event(), "external", null, 100);
            assertThrows(IllegalArgumentException.class, () -> metering.finish(invalid, "settled"));
            // 同为内部请求才会进入 Mapper，检验数据库条件不会跨用途结算。
            var wrong = new GwUsageRecorder.Attempt(attempt.event(), "embedding", null, 100);
            assertFalse(metering.finish(wrong, "settled"));
            jdbcTemplate.update("UPDATE gateway.gw_usage_log SET create_time=now()-interval '2 months' WHERE organization_id=?", org);
            var pending = usageLogDao.budget(org, "member");
            assertEquals(100L, pending.dayTokens());
            assertEquals(100L, pending.monthTokens());
            assertTrue(pending.dayCost().signum() > 0);
            assertFalse(pending.pendingWithoutLimit());
            assertEquals(0L, usageLogDao.budget(org, "other").monthTokens());
            assertTrue(metering.finish(attempt, "settled"));
            assertEquals(0L, usageLogDao.budget(org, "member").monthTokens());
            jdbcTemplate.update("UPDATE gateway.gw_usage_log SET create_time=now(), cost_state='unpriced', estimated_cost=0 WHERE organization_id=?", org);
            var unpriced = usageLogDao.budget(org, "member");
            assertTrue(unpriced.dayPriceMissing());
            assertTrue(unpriced.monthPriceMissing());
            assertEquals(10L, unpriced.dayTokens());
        } finally {
            clean(org);
        }
    }

    /** 采用故障连接，确认频率校验失败不会放行调用。 */
    @Test
    void rejectsRedisOutage() {
        var cache = org.mockito.Mockito.mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        org.mockito.Mockito.when(cache.opsForValue()).thenThrow(
                new org.springframework.data.redis.RedisConnectionFailureException("unavailable"));
        var guard = new GwQuotaGuardService(
                org.mockito.Mockito.mock(com.haoz.openwork.gateway.module.quota.dao.GwUsageLimitPolicyDao.class),
                org.mockito.Mockito.mock(com.haoz.openwork.gateway.module.usage.dao.GwUsageLogDao.class),
                org.mockito.Mockito.mock(org.mybatis.spring.SqlSessionTemplate.class), cache);
        assertEquals("rate_limit_unavailable", assertThrows(DenApiException.class,
                () -> guard.checkBeforeForward("test", "user")).getCode());
    }

    /** 不可从价格缺失、无上界或历史零值推断免费。 */
    @Test
    void refusesUnknownBounds() {
        var org = UUID.randomUUID().toString();
        var limit = new GwQuotaPolicyForm();
        limit.setDailyCostLimit(BigDecimal.TEN);
        quotaGuardService.upsertPolicy(org, "org_default", null, limit);
        try {
            var unknown = new GwUsageRecorder.Attempt(attempt(org, "key").event(), "external", null, 0);
            assertEquals("budget_unknown", assertThrows(DenApiException.class, () -> metering.reserve(unknown)).getCode());
            var free = new GwUsageRecorder.Attempt(new GwUsageRecorder.UsageEvent(UUID.randomUUID().toString(), org,
                    "member", null, "provider", "alias", "model", 0, 0, 0, 0, BigDecimal.ZERO, null, 0, null),
                    "generation", null, 100);
            assertEquals("budget_unknown", assertThrows(DenApiException.class, () -> metering.reserve(free)).getCode());
        } finally {
            clean(org);
        }
    }

    /** 同一预算的内部与外部请求竞争最后一份额度，重置不清未决记录。 */
    @Test
    void onlyOneAttemptCanReserveTheLastBudget() throws Exception {
        String org = UUID.randomUUID().toString();
        var limit = new GwQuotaPolicyForm();
        limit.setDailyTokenLimit(100L);
        quotaGuardService.upsertPolicy(org, "org_default", null, limit);
        var external = attempt(org, "key");
        var internal = attempt(org, null);
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var a = pool.submit(() -> compete(barrier, external));
            var b = pool.submit(() -> compete(barrier, internal));
            boolean first = a.get(10, TimeUnit.SECONDS);
            assertEquals(!first, b.get(10, TimeUnit.SECONDS));
            var winner = first ? external : internal;
            var other = first ? internal : external;
            assertEquals(100L, quotaGuardService.getCurrentCounters(org, "member").dailyTokens());
            assertEquals(0L, metering.getOrgUsageSummary(org, 1).getTotalTokens());
            assertFalse(metering.reserve(winner));
            assertTrue(metering.finish(winner, "unknown"));
            assertFalse(metering.finish(winner, "released"));
            jdbcTemplate.update("UPDATE gateway.gw_usage_log SET create_time=now()-interval '2 months' WHERE organization_id=?", org);
            var reset = metering.submitResetRequest(org, "member", "test");
            metering.reviewResetRequest(org, reset.getId(), "test", null);
            assertThrows(DenApiException.class, () -> metering.reserve(other));
            assertEquals(100L, quotaGuardService.getCurrentCounters(org, "member").monthlyTokens());
        } finally {
            pool.shutdownNow();
            clean(org);
        }
    }

    /** 结算只替换预占，重复回执、未发出释放均不能造成重复消费。 */
    @Test
    void replacesHoldWithReceiptExactlyOnce() {
        String org = UUID.randomUUID().toString();
        var limit = new GwQuotaPolicyForm();
        limit.setDailyCostLimit(new BigDecimal("0.000200"));
        quotaGuardService.upsertPolicy(org, "member", "member", limit);
        try {
            var one = attempt(org, null);
            var two = attempt(org, "key");
            assertTrue(metering.reserve(one));
            assertThrows(DenApiException.class, () -> metering.reserve(two));
            assertTrue(metering.finish(one, "released"));
            assertTrue(metering.reserve(two));
            assertTrue(metering.finish(two, "settled"));
            assertFalse(metering.finish(two, "settled"));
            var actual = quotaGuardService.getCurrentCounters(org, "member");
            assertEquals(10L, actual.dailyTokens());
            assertEquals(0, actual.dailyCost().compareTo(new BigDecimal("0.000014")));
            assertEquals(10L, metering.getOrgUsageSummary(org, 1).getTotalTokens());
        } finally {
            clean(org);
        }
    }

    /** 合成模型一次最多计费一百个 Token。 */
    private GwUsageRecorder.Attempt attempt(String org, String key) {
        return new GwUsageRecorder.Attempt(new GwUsageRecorder.UsageEvent(UUID.randomUUID().toString(), org,
                "member", key, "provider", "alias", "model", 200, 6, 4, 0, BigDecimal.ONE, BigDecimal.valueOf(2), 10, 1),
                key == null ? "generation" : "external", null, 100);
    }

    /** 同时放行两个独立事务。 */
    private boolean compete(CyclicBarrier barrier, GwUsageRecorder.Attempt event) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            return metering.reserve(event);
        } catch (DenApiException error) {
            assertEquals("daily_token_limit_exceeded", error.getCode());
            return false;
        }
    }

    /** 仅删除此次随机组织的试验行。 */
    private void clean(String org) {
        jdbcTemplate.update("DELETE FROM gateway.gw_usage_log WHERE organization_id=?", org);
        jdbcTemplate.update("DELETE FROM gateway.gw_usage_reset_request WHERE organization_id=?", org);
        jdbcTemplate.update("DELETE FROM gateway.gw_usage_limit_policy WHERE organization_id=?", org);
    }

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
            metering.recordSync(new GwUsageRecorder.UsageEvent(UUID.randomUUID().toString(), orgId, userId, key.getId(),
                    provider.getId(), "gwm_test", "gpt-4o-mini", 200, 50, 50, 0, null, null, 1, null));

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
