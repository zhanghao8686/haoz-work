package net.lab1024.sa.admin.openwork;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.gateway.module.quota.service.GwQuotaGuardService;
import com.haoz.openwork.gateway.module.usage.domain.vo.GwResetRequestVO;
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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T8.2 sa-admin AI 网关管理接口（ResponseDTO + 上游脱敏 + 连通性测试 + 额度与提额审批）测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class AdminOpenworkGatewayControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GwQuotaGuardService quotaGuardService;

    @Autowired
    private GwUsageMeteringService meteringService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldManageProvidersTestConnectivitySetQuotaAndApproveResetViaResponseDto() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String orgId = "org_admgw_" + suffix;
        String userId = "usr_admgw_" + suffix;
        String secretKey = "sk-admin-gw-" + suffix;

        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/models", exchange -> {
            byte[] resp = "{\"data\":[{\"id\":\"gpt-4o\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockUpstream.start();
        int port = mockUpstream.getAddress().getPort();

        String saLoginId = "1:1";
        String adminToken = StpUtil.createLoginSession(saLoginId);

        try {
            // 1. 新增上游提供商（ResponseDTO 脱敏，零明文 Key）
            String createBody = mockMvc.perform(post("/admin/openwork/gateway/org/" + orgId + "/providers/create")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "name", "Admin Mock OpenAI",
                                    "protocolFamily", "openai",
                                    "baseUrl", "http://127.0.0.1:" + port,
                                    "apiKey", secretKey))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.hasApiKey").value(true))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(createBody.contains(secretKey));
            String providerId = objectMapper.readTree(createBody).path("data").path("id").asText();

            // 2. 一键测试连通性 -> reachable=true, httpStatus=200
            mockMvc.perform(post("/admin/openwork/gateway/org/" + orgId + "/providers/" + providerId + "/test")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.reachable").value(true))
                    .andExpect(jsonPath("$.data.httpStatus").value(200));

            // 3. 添加 gwm_* 模型目录
            mockMvc.perform(post("/admin/openwork/gateway/org/" + orgId + "/models/add")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "providerId", providerId,
                                    "gatewayModelId", "gwm_admin_4o",
                                    "upstreamModelName", "gpt-4o",
                                    "displayName", "Admin GPT-4o",
                                    "inputPricePerMillion", new BigDecimal("2.0"),
                                    "outputPricePerMillion", new BigDecimal("8.0"),
                                    "isDefault", true))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.gatewayModelId").value("gwm_admin_4o"));

            // 4. 配置组织默认额度 + 提交提额申请 + 管理员通过审批
            mockMvc.perform(post("/admin/openwork/gateway/org/" + orgId + "/quota/org-default")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("dailyTokenLimit", 1000, "rpmLimit", 30))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            GwResetRequestVO resetReq = meteringService.submitResetRequest(orgId, userId, "申请提额");
            mockMvc.perform(get("/admin/openwork/gateway/org/" + orgId + "/reset-requests")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1));

            mockMvc.perform(post("/admin/openwork/gateway/org/" + orgId + "/reset-requests/" + resetReq.getId() + "/review")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("approved", true, "reviewNote", "同意", "newDailyTokenLimit", 5000))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.status").value("approved"));
        } finally {
            StpUtil.logout(saLoginId);
            quotaGuardService.resetMemberCounters(orgId, userId);
            mockUpstream.stop(0);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_reset_request WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_limit_policy WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id = ?", orgId);
        }
    }
}
