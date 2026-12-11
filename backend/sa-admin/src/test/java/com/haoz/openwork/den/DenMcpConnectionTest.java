package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 企业受管 MCP 连接 CRUD、预设、能力探测（含 SSRF 拦截）与连通性校验集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenMcpConnectionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenAuthService authService;

    @Test
    void mcpConnectionCrudDiscoverCheckAndSsrfGuard() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "mcp-a-" + suffix + "@haoz.work";
        String emailB = "mcp-b-" + suffix + "@haoz.work";
        DenOrganizationEntity orgA = organizationFacade.createOrganization(
                "mcp-a-" + suffix, "MCP Org A", 10, emailA, "Owner A", "Pass123456!", 1L);
        organizationFacade.createOrganization(
                "mcp-b-" + suffix, "MCP Org B", 10, emailB, "Owner B", "Pass123456!", 1L);

        String tokenA = authService.loginWithPassword(emailA, "Pass123456!", "web").getToken();
        String tokenB = authService.loginWithPassword(emailB, "Pass123456!", "web").getToken();

        // 启动本地 Mock MCP 服务端用于探测与连通校验
        HttpServer mockMcp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockMcp.createContext("/mcp", exchange -> {
            byte[] resp = "{\"jsonrpc\":\"2.0\",\"result\":{\"protocolVersion\":\"2025-03-26\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockMcp.createContext("/.well-known/oauth-authorization-server", exchange -> {
            byte[] resp = "{\"authorization_endpoint\":\"http://127.0.0.1/oauth/authorize\",\"token_endpoint\":\"http://127.0.0.1/oauth/token\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockMcp.start();
        String mockUrl = "http://127.0.0.1:" + mockMcp.getAddress().getPort() + "/mcp";

        try {
            // 1. 预设清单返回非空
            mockMvc.perform(get("/v1/mcp-connections/presets")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.presets[0].slug").isNotEmpty());

            // 2. SSRF 拦截云元数据地址
            mockMvc.perform(post("/v1/mcp-connections/discover")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"endpointUrl\":\"http://169.254.169.254/latest/meta-data/\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("blocked_endpoint_host"));

            // 3. 探测本地 Mock MCP 端点：可达且识别 OAuth 元数据
            mockMvc.perform(post("/v1/mcp-connections/discover")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"endpointUrl\":\"" + mockUrl + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reachable").value(true))
                    .andExpect(jsonPath("$.oauthDetected").value(true));

            // 4. 组织 A 新建受管 MCP 连接
            MvcResult createRes = mockMvc.perform(post("/v1/mcp-connections")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"企业 Jira MCP\",\"slug\":\"jira-mcp\",\"transportType\":\"streamable_http\",\"endpointUrl\":\""
                                    + mockUrl + "\",\"authMode\":\"shared_api_key\",\"enabled\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").isNotEmpty())
                    .andExpect(jsonPath("$.credentialStatus").value("org_credential_missing"))
                    .andReturn();
            JsonNode created = objectMapper.readTree(createRes.getResponse().getContentAsString());
            String connId = created.path("id").asText();
            assertThat(connId).startsWith("mcp_");
            assertThat(created.path("organizationId").asText()).isEqualTo(orgA.getId());

            // 5. 连通性检查通过
            mockMvc.perform(post("/v1/mcp-connections/" + connId + "/check")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reachable").value(true))
                    .andExpect(jsonPath("$.httpStatus").value(200));

            // 6. 组织 A 查询可见，组织 B 跨租户隔离不可见且 check 返回 404
            mockMvc.perform(get("/v1/mcp-connections?scope=usable")
                            .header("Authorization", "Bearer " + tokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections[0].id").value(connId));

            mockMvc.perform(get("/v1/mcp-connections?scope=usable")
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections").isEmpty());

            mockMvc.perform(post("/v1/mcp-connections/" + connId + "/check")
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isNotFound());
        } finally {
            mockMcp.stop(0);
        }
    }
}
