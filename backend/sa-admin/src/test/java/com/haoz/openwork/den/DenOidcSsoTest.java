package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.sso.domain.form.DenSsoProviderSaveForm;
import com.haoz.openwork.den.module.sso.domain.vo.DenSsoProviderVO;
import com.haoz.openwork.den.module.sso.service.DenSsoService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通用 OIDC 企业单点登录（域名发现、PKCE 发起、Mock OIDC IdP 回调与成员自动绑定）集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenOidcSsoTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenSsoService ssoService;

    @Test
    void oidcDiscoveryPkceStartAndCallbackAutoProvisionMember() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "sso-" + suffix + ".corp.local";
        String ownerEmail = "owner@" + domain;
        String newEmpEmail = "new-emp@" + domain;

        DenOrganizationEntity org = organizationFacade.createOrganization(
                "sso-" + suffix, "SSO Corp", 10, ownerEmail, "Owner", "Pass123456!", 1L);

        HttpServer mockIdp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + mockIdp.getAddress().getPort();
        mockIdp.createContext("/.well-known/openid-configuration", exchange -> {
            String meta = "{\"issuer\":\"" + issuer + "\",\"authorization_endpoint\":\"" + issuer
                    + "/authorize\",\"token_endpoint\":\"" + issuer + "/token\"}";
            byte[] resp = meta.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockIdp.createContext("/token", exchange -> {
            String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            long exp = Instant.now().plusSeconds(600).getEpochSecond();
            String payloadJson = "{\"iss\":\"" + issuer + "\",\"aud\":\"haoz-oidc-client\",\"sub\":\"u-123\",\"email\":\""
                    + newEmpEmail + "\",\"name\":\"SSO Employee\",\"exp\":" + exp + "}";
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
            String idToken = header + "." + payload + ".mock-signature";
            byte[] resp = ("{\"access_token\":\"oidc-at-1\",\"id_token\":\"" + idToken + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockIdp.start();

        try {
            DenSsoProviderSaveForm form = new DenSsoProviderSaveForm();
            form.setProtocol("oidc");
            form.setEmailDomain(domain);
            form.setIssuerUrl(issuer);
            form.setClientId("haoz-oidc-client");
            form.setClientSecret("super-secret-oidc-key");
            form.setEnforced(false);
            form.setEnabled(true);
            DenSsoProviderVO saved = ssoService.saveProvider(org.getId(), form, "admin");
            assertThat(saved.isHasClientSecret()).isTrue();

            // 1. 域名发现命中企业 SSO
            mockMvc.perform(get("/v1/auth/sso/discover").param("email", newEmpEmail))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ssoEnabled").value(true))
                    .andExpect(jsonPath("$.providerId").value(saved.getId()));

            // 2. 发起 OIDC PKCE 登录
            MvcResult startRes = mockMvc.perform(get("/v1/auth/sso/oidc/" + saved.getId() + "/start"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.authUrl").isNotEmpty())
                    .andReturn();
            JsonNode startJson = objectMapper.readTree(startRes.getResponse().getContentAsString());
            assertThat(startJson.path("authUrl").asText()).contains("code_challenge_method=S256");
            String state = startJson.path("state").asText();

            // 3. OIDC 回调自动建号、加入组织并签发 ow_ses_* 令牌
            MvcResult cbRes = mockMvc.perform(get("/v1/auth/sso/oidc/" + saved.getId() + "/callback")
                            .param("state", state)
                            .param("code", "mock-oidc-code"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty())
                    .andExpect(jsonPath("$.user.email").value(newEmpEmail))
                    .andExpect(jsonPath("$.activeOrgId").value(org.getId()))
                    .andReturn();
            String token = objectMapper.readTree(cbRes.getResponse().getContentAsString()).path("token").asText();
            assertThat(token).startsWith("ow_ses_");

            // 4. 签发的令牌可直接访问 /v1/me
            mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.user.email").value(newEmpEmail));
        } finally {
            mockIdp.stop(0);
        }
    }
}
