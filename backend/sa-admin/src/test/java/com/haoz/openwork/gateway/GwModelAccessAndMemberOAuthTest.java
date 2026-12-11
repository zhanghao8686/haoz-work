package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.gateway.module.access.domain.form.GwModelAccessRuleForm;
import com.haoz.openwork.gateway.module.access.service.GwModelAccessService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 P5.2：模型细粒度访问权限过滤与 403 拦截 + member_oauth 成员个人 OAuth 上游凭据绑定与按需解密转发。
 *
 * @author haoz
 * @date 2026-12-11
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class GwModelAccessAndMemberOAuthTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwModelAccessService modelAccessService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Test
    void shouldEnforceModelAccessAndMemberOAuthCredentials() throws Exception {
        AtomicReference<String> receivedAuthHeader = new AtomicReference<>();
        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/v1/chat/completions", exchange -> {
            receivedAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] resp = "{\"id\":\"cmpl_1\",\"choices\":[{\"message\":{\"content\":\"ok\"}}],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        mockUpstream.start();

        try {
            String mockBase = "http://127.0.0.1:" + mockUpstream.getAddress().getPort() + "/v1";
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            String ownerEmail = "p52-" + suffix + "@haoz.work";

            DenOrganizationEntity org = organizationFacade.createOrganization(
                    "p52-" + suffix, "P52 Org", 10, ownerEmail, "P52 Owner", "P52Owner123!", 1L);

            String loginBody = mockMvc.perform(post("/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + ownerEmail + "\",\"password\":\"P52Owner123!\"}"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode loginNode = objectMapper.readTree(loginBody);
            String ownerToken = loginNode.path("token").asText();
            String ownerUserId = loginNode.path("user").path("id").asText();

            // 1. 创建组织密钥提供商 + 仅允许指定用户调用的模型
            GwProviderCreateForm orgProvForm = new GwProviderCreateForm();
            orgProvForm.setName("Org Key Provider");
            orgProvForm.setProtocolFamily("openai");
            orgProvForm.setBaseUrl(mockBase);
            orgProvForm.setApiKey("sk-org-key");
            GwUpstreamProviderVO orgProv = catalogService.createProvider(org.getId(), orgProvForm);

            GwModelCatalogForm restrictedModelForm = new GwModelCatalogForm();
            restrictedModelForm.setProviderId(orgProv.getId());
            restrictedModelForm.setGatewayModelId("gwm_restricted");
            restrictedModelForm.setUpstreamModelName("gpt-4o");
            restrictedModelForm.setDisplayName("Restricted Model");
            GwModelCatalogVO restrictedModel = catalogService.addModel(org.getId(), restrictedModelForm);

            GwModelAccessRuleForm allowOtherOnly = new GwModelAccessRuleForm();
            allowOtherOnly.setSubjectType("user");
            allowOtherOnly.setSubjectId("usr_vip_only");
            allowOtherOnly.setAllowFlag(true);
            modelAccessService.replaceRules(org.getId(), restrictedModel.getId(), List.of(allowOtherOnly));

            // 目录拉取（scope=usable）中 owner 不应看到 gwm_restricted
            String usableBody = mockMvc.perform(get("/v1/inference-providers?scope=usable")
                            .header("Authorization", "Bearer " + ownerToken)
                            .header("X-Den-Org-Id", org.getId()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(usableBody).doesNotContain("gwm_restricted");

            // 代理调用时应直接拦截返回 403
            String ownerGwKey = apiKeyService.issueKey(org.getId(), ownerUserId, orgProv.getId()).getApiKey();
            mockMvc.perform(post("/api/v1/providers/" + orgProv.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + ownerGwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_restricted\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":false}"))
                    .andExpect(status().isForbidden());

            // 2. 创建 member_oauth 模式提供商（无需组织 API Key）
            GwProviderCreateForm oauthProvForm = new GwProviderCreateForm();
            oauthProvForm.setName("Personal OAuth Provider");
            oauthProvForm.setProtocolFamily("openai");
            oauthProvForm.setBaseUrl(mockBase);
            oauthProvForm.setAuthMode("member_oauth");
            GwUpstreamProviderVO oauthProv = catalogService.createProvider(org.getId(), oauthProvForm);

            GwModelCatalogForm oauthModelForm = new GwModelCatalogForm();
            oauthModelForm.setProviderId(oauthProv.getId());
            oauthModelForm.setGatewayModelId("gwm_personal");
            oauthModelForm.setUpstreamModelName("gpt-4o-mini");
            oauthModelForm.setDisplayName("Personal Model");
            catalogService.addModel(org.getId(), oauthModelForm);

            // 未绑定个人凭据前，/v1/inference-providers 返回 member_auth_required 与 authorizationRequests
            String beforeBind = mockMvc.perform(get("/v1/inference-providers")
                            .header("Authorization", "Bearer " + ownerToken)
                            .header("X-Den-Org-Id", org.getId()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode beforeNode = objectMapper.readTree(beforeBind);
            assertThat(beforeBind).contains("member_auth_required");
            assertThat(beforeNode.path("authorizationRequests").size()).isGreaterThanOrEqualTo(1);

            // 成员绑定个人 OAuth 令牌
            mockMvc.perform(post("/v1/inference-providers/" + oauthProv.getId() + "/member-credential")
                            .header("Authorization", "Bearer " + ownerToken)
                            .header("X-Den-Org-Id", org.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"accessToken\":\"member-oauth-secret-xyz\",\"expiresInSeconds\":3600}"))
                    .andExpect(status().isOk());

            // 绑定后 credentialStatus 变为 ready，且网关代理使用成员个人令牌转发到上游
            String afterBind = mockMvc.perform(get("/v1/inference-providers")
                            .header("Authorization", "Bearer " + ownerToken)
                            .header("X-Den-Org-Id", org.getId()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(afterBind).contains("\"credentialSetId\":\"gcs_");
            assertThat(afterBind).doesNotContain("member-oauth-secret-xyz");

            String oauthGwKey = apiKeyService.issueKey(org.getId(), ownerUserId, oauthProv.getId()).getApiKey();
            MvcResult asyncRes = mockMvc.perform(post("/api/v1/providers/" + oauthProv.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + oauthGwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_personal\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":false}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            mockMvc.perform(asyncDispatch(asyncRes)).andExpect(status().isOk());
            assertThat(receivedAuthHeader.get()).isEqualTo("Bearer member-oauth-secret-xyz");
        } finally {
            mockUpstream.stop(0);
        }
    }
}
