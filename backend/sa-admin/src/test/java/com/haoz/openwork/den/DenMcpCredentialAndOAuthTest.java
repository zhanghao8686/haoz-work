package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.mcp.dao.DenMcpCredentialDao;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MCP 共享凭据、成员个人凭据与 OAuth2 PKCE 授权流集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenMcpCredentialAndOAuthTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenAuthService authService;

    @Autowired
    private DenMcpCredentialDao credentialDao;

    @Test
    void sharedMemberCredentialsAndOAuthPkceFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = "mcp-oauth-" + suffix + "@haoz.work";
        organizationFacade.createOrganization(
                "mcp-oa-" + suffix, "MCP OAuth Org", 10, email, "Owner", "Pass123456!", 1L);
        String token = authService.loginWithPassword(email, "Pass123456!", "web").getToken();

        // 启动本地 Mock OAuth2 Token Server
        HttpServer mockOAuth = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockOAuth.createContext("/oauth/token", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(reqBody).contains("grant_type=authorization_code");
            assertThat(reqBody).contains("code=mock-auth-code-123");
            assertThat(reqBody).contains("code_verifier=");
            byte[] resp = "{\"access_token\":\"mcp_oauth_secret_tok_999\",\"token_type\":\"Bearer\",\"expires_in\":3600}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockOAuth.start();
        String mockBase = "http://127.0.0.1:" + mockOAuth.getAddress().getPort();

        try {
            // 1. 共享密钥型 MCP：未配凭据 -> org_credential_missing -> 配共享凭据后变 ready 且零明文回显
            MvcResult sharedConnRes = mockMvc.perform(post("/v1/mcp-connections")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"内部文档 MCP\",\"slug\":\"docs-mcp\",\"endpointUrl\":\"" + mockBase
                                    + "/mcp\",\"authMode\":\"shared_api_key\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.credentialStatus").value("org_credential_missing"))
                    .andReturn();
            String sharedConnId = objectMapper.readTree(sharedConnRes.getResponse().getContentAsString()).path("id").asText();

            MvcResult savedShared = mockMvc.perform(put("/v1/mcp-connections/" + sharedConnId + "/shared-credential")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"apiKey\":\"sk-shared-mcp-plain-secret\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.credentialStatus").value("ready"))
                    .andExpect(jsonPath("$.hasSharedCredential").value(true))
                    .andReturn();
            assertThat(savedShared.getResponse().getContentAsString()).doesNotContain("sk-shared-mcp-plain-secret");

            // 2. 成员个人 OAuth2 PKCE 型 MCP：connect/start -> callback -> ready -> disconnect -> member_auth_required
            MvcResult oauthConnRes = mockMvc.perform(post("/v1/mcp-connections")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"GitHub MCP\",\"slug\":\"github-mcp\",\"endpointUrl\":\"" + mockBase
                                    + "/mcp\",\"authMode\":\"member_oauth\",\"oauthClientSecret\":\"oauth-cli-sec-888\","
                                    + "\"oauthConfig\":{\"authorizationUrl\":\"" + mockBase + "/oauth/authorize\","
                                    + "\"tokenUrl\":\"" + mockBase + "/oauth/token\",\"clientId\":\"haoz-client\",\"scope\":\"repo\"}}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.credentialStatus").value("member_auth_required"))
                    .andReturn();
            String oauthConnId = objectMapper.readTree(oauthConnRes.getResponse().getContentAsString()).path("id").asText();
            assertThat(oauthConnRes.getResponse().getContentAsString()).doesNotContain("oauth-cli-sec-888");

            MvcResult startRes = mockMvc.perform(post("/v1/mcp-connections/" + oauthConnId + "/connect/start")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authUrl").isNotEmpty())
                    .andExpect(jsonPath("$.state").isNotEmpty())
                    .andReturn();
            JsonNode startJson = objectMapper.readTree(startRes.getResponse().getContentAsString());
            String state = startJson.path("state").asText();
            assertThat(startJson.path("authUrl").asText()).contains("code_challenge_method=S256");

            MvcResult cbRes = mockMvc.perform(get("/v1/mcp-connections/oauth/callback")
                            .param("state", state)
                            .param("code", "mock-auth-code-123"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.credentialStatus").value("ready"))
                    .andExpect(jsonPath("$.hasMemberCredential").value(true))
                    .andReturn();
            assertThat(cbRes.getResponse().getContentAsString()).doesNotContain("mcp_oauth_secret_tok_999");

            // 断开个人账号后立即回到 member_auth_required
            mockMvc.perform(post("/v1/mcp-connections/" + oauthConnId + "/disconnect-my-account")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.credentialStatus").value("member_auth_required"))
                    .andExpect(jsonPath("$.hasMemberCredential").value(false));
        } finally {
            mockOAuth.stop(0);
        }
    }
}
