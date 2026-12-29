package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenEmailOtpService;
import com.haoz.openwork.den.module.sso.domain.form.DenSsoProviderSaveForm;
import com.haoz.openwork.den.module.sso.service.DenSsoService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 用回环身份源、临时签名密钥和真实 Redis 核验企业登录。
 *
 * @author haoz
 * @date 2026-12-29
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenOidcSsoTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper json;
    @Autowired private DenOrganizationFacade organizations;
    @Autowired private DenSsoService sso;
    @Autowired private DenEmailOtpService otp;
    @Autowired private StringRedisTemplate redis;

    private static final String CLIENT = "test-work-client";
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);
    private final String domain = "sso-" + suffix + ".corp.local";
    private final String owner = "owner@" + domain;
    private final String employee = "new-emp@" + domain;
    private final String secret = UUID.randomUUID().toString();
    private final DenSsoProviderSaveForm form = new DenSsoProviderSaveForm();
    private String orgId;
    private String providerId;
    private String base;
    private String issuer;
    private String state;
    private String nonce;
    private HttpServer idp;
    private RSAKey signer;
    private volatile String idToken;
    private volatile String metadataIssuer;

    /** 每个用例独立建组织，公钥与签名均来自本次临时身份源。 */
    @BeforeEach
    void prepare() throws Exception {
        orgId = organizations.createOrganization("sso-" + suffix, "SSO Corp", 10, owner,
                "Owner", secret, 1L).getId();
        signer = new RSAKeyGenerator(2048).keyID(suffix).generate();
        idp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + idp.getAddress().getPort();
        metadataIssuer = issuer;
        idp.createContext("/.well-known/openid-configuration", exchange -> reply(exchange, Map.of(
                "issuer", metadataIssuer, "authorization_endpoint", issuer + "/authorize",
                "token_endpoint", issuer + "/token", "jwks_uri", issuer + "/keys")));
        idp.createContext("/keys", exchange -> reply(exchange, new JWKSet(signer.toPublicJWK()).toJSONObject()));
        idp.createContext("/token", exchange -> reply(exchange, Map.of("id_token", idToken)));
        idp.start();
        form.setEmailDomain(domain);
        form.setIssuerUrl(issuer);
        form.setClientId(CLIENT);
        form.setClientSecret(secret);
        form.setEnabled(true);
        var saved = sso.saveProvider(orgId, form, "admin");
        assertThat(saved.isHasClientSecret()).isTrue();
        providerId = saved.getId();
        base = "/v1/auth/sso/oidc/" + providerId;
    }

    /** 释放本用例的回环端口。 */
    @AfterEach
    void stop() {
        if (idp != null) idp.stop(0);
    }

    /** 返回标准 JSON，绝不把密钥或登录凭据写进测试日志。 */
    private void reply(HttpExchange exchange, Object value) throws IOException {
        byte[] bytes = json.writeValueAsBytes(value);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** 从实际授权 URL 提取本轮登录标识。 */
    private void start() throws Exception {
        var response = mockMvc.perform(get(base + "/start")).andExpect(status().isOk()).andReturn().getResponse();
        JsonNode data = json.readTree(response.getContentAsByteArray());
        var query = UriComponentsBuilder.fromUriString(data.path("authUrl").asText()).build().getQueryParams();
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256");
        state = data.path("state").asText();
        assertThat(query.getFirst("state")).isEqualTo(state);
        nonce = query.getFirst("nonce");
    }

    /** 构造本轮正确的企业身份，各反例再单独修改一项。 */
    private JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(issuer).audience(CLIENT).subject("employee-123")
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("nonce", nonce).claim("email", employee).claim("email_verified", true);
    }

    /** 只在身份源一侧签发测试身份。 */
    private String sign(JWTClaimsSet.Builder claims, RSAKey key) throws Exception {
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(suffix).build(), claims.build());
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }

    /** 使用当前一次性状态完成换码。 */
    private ResultActions callback() throws Exception {
        return mockMvc.perform(get(base + "/callback").param("state", state).param("code", "test-code")
                .accept(MediaType.APPLICATION_JSON));
    }

    /** 登录页可发现企业入口，浏览器跳转不直接展示长期令牌。 */
    @Test
    void loginPageStartsSso() throws Exception {
        mockMvc.perform(get("/login")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/v1/auth/sso/discover")));
        start();
        idToken = sign(claims(), signer);
        mockMvc.perform(get(base + "/callback").param("state", state).param("code", "test-code")
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(containsString("sessionStorage")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("ow_ses_"))));
    }

    /** 检查发现、验签、自动建号、再次登录、身份查询与防重放。 */
    @Test
    void oidcDiscoveryPkceStartAndCallbackAutoProvisionMember() throws Exception {
        mockMvc.perform(get("/v1/auth/sso/discover").param("email", "  " + employee + " "))
                .andExpect(jsonPath("$.ssoEnabled").value(true)).andExpect(jsonPath("$.providerId").value(providerId));
        for (int i = 0; i < 2; i++) {
            start();
            assertThat(nonce).isNotBlank().isNotEqualTo(state);
            idToken = sign(claims(), signer);
            var response = callback().andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(employee))
                    .andExpect(jsonPath("$.activeOrgId").value(orgId)).andReturn().getResponse();
            String session = json.readTree(response.getContentAsByteArray()).path("token").asText();
            assertThat(session).startsWith("ow_ses_");
            mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + session))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(employee));
            callback().andExpect(status().isUnauthorized());
        }
        assertThat(organizations.countActiveMembers(orgId)).isEqualTo(2);
    }

    /** 只有已配置的公钥能验证身份，失败时不创建成员。 */
    @Test
    void rejectsUnverifiedCallback() throws Exception {
        start();
        idToken = sign(claims(), new RSAKeyGenerator(2048).generate());
        callback().andExpect(status().isUnauthorized());
        assertThat(organizations.countActiveMembers(orgId)).isOne();
    }

    /** 核实签名之外的受众、有效期、身份和本次请求绑定。 */
    @Test
    void rejectsInvalidClaims() throws Exception {
        for (String field : List.of("nonce", "iss", "aud", "exp", "iat", "sub", "azp", "email_verified", "nbf")) {
            start();
            var invalid = claims();
            switch (field) {
                case "exp", "iat", "sub" -> invalid.claim(field, null);
                case "email_verified" -> invalid.claim(field, false);
                case "nbf" -> invalid.notBeforeTime(Date.from(Instant.now().plusSeconds(3600)));
                default -> invalid.claim(field, "not-the-expected-value");
            }
            idToken = sign(invalid, signer);
            callback().andExpect(status().isUnauthorized());
        }
        assertThat(organizations.countActiveMembers(orgId)).isOne();
    }

    /** 对称签名只能由管理员显式选用。 */
    @Test
    void macRequiresExplicitRegistration() throws Exception {
        for (boolean enabled : List.of(false, true)) {
            if (enabled) {
                form.setExtraConfig(Map.of("id_token_signed_response_alg", "HS256"));
                sso.saveProvider(orgId, form, "admin");
            }
            start();
            var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims().build());
            jwt.sign(new MACSigner(secret));
            idToken = jwt.serialize();
            callback().andExpect(enabled ? status().isOk() : status().isUnauthorized());
        }
    }

    /** 禁用、未知域、身份源不匹配和登录期间修改配置均不能继续。 */
    @Test
    void rejectsInvalidOrChangedProvider() throws Exception {
        mockMvc.perform(get("/v1/auth/sso/discover").param("email", "user@unknown.invalid"))
                .andExpect(jsonPath("$.ssoEnabled").value(false));
        mockMvc.perform(get("/v1/auth/sso/oidc/missing/start")).andExpect(status().isNotFound());
        metadataIssuer = issuer + "/other";
        mockMvc.perform(get(base + "/start")).andExpect(status().isBadRequest());
        metadataIssuer = issuer;
        start();
        idToken = sign(claims(), signer);
        form.setClientId("updated");
        sso.saveProvider(orgId, form, "admin");
        callback().andExpect(status().isUnauthorized());
        form.setEnabled(false);
        sso.saveProvider(orgId, form, "admin");
        mockMvc.perform(get("/v1/auth/sso/discover").param("email", employee))
                .andExpect(jsonPath("$.ssoEnabled").value(false));
        mockMvc.perform(get(base + "/start")).andExpect(status().isNotFound());
    }

    /** 其他组织的同邮箱账号必须先由管理员明确处理归属。 */
    @Test
    void doesNotMergeAnUnrelatedOrganization() throws Exception {
        organizations.createOrganization("other-" + suffix, "Other", 10, employee, "Other", secret, 1L);
        start();
        idToken = sign(claims(), signer);
        callback().andExpect(status().isForbidden());
        assertThat(organizations.countActiveMembers(orgId)).isOne();
    }

    /** 禁用时也不能把密钥保留给变更后的换码地址。 */
    @Test
    void changingEndpointsRequiresNewCredentials() {
        form.setClientSecret(null);
        form.setEnabled(false);
        form.setExtraConfig(Map.of("token_endpoint", issuer + "/new-token"));
        assertThatThrownBy(() -> sso.saveProvider(orgId, form, "admin"))
                .isInstanceOf(DenApiException.class).hasMessageContaining("Client Secret");
    }

    /** 公开配置不接受未声明的密钥参数，也不能显示既有密钥。 */
    @Test
    void onlyPublicProviderOptionsCanBeSaved() {
        form.setExtraConfig(Map.of("client_secret", secret));
        assertThatThrownBy(() -> sso.saveProvider(orgId, form, "admin"))
                .isInstanceOf(DenApiException.class);
        assertThat(sso.listProviders(orgId).get(0).getExtraConfig()).isEmpty();
    }

    /** 席位已满时拒绝建号，现有有效成员仍能登录。 */
    @Test
    void newMembersRespectSeatLimits() throws Exception {
        organizations.updateOrganization(orgId, "SSO Corp", "active", 1);
        start();
        idToken = sign(claims(), signer);
        callback().andExpect(status().isConflict());
        assertThat(organizations.countActiveMembers(orgId)).isOne();
        start();
        idToken = sign(claims().claim("email", owner), signer);
        callback().andExpect(status().isOk());
    }

    /** 真实 Host 不能替代固定公开地址，且不能以普通 HTTP 连接外部身份源。 */
    @Test
    void rejectsUntrustedOrigins() throws Exception {
        mockMvc.perform(get(base + "/start").header("Host", "org.example.invalid"))
                .andExpect(status().isBadRequest());
        form.setIssuerUrl("http://org.example.invalid");
        assertThatThrownBy(() -> sso.saveProvider(orgId, form, "admin")).isInstanceOf(DenApiException.class);
    }

    /** 强制单点登录同时约束密码、验证码和兼容登录入口。 */
    @Test
    void enforcesSsoAcrossLocalLoginMethods() throws Exception {
        otp.sendOtp(owner);
        String code = redis.opsForValue().get("openwork:den:otp:code:" + owner);
        form.setEnforced(true);
        sso.saveProvider(orgId, form, "admin");
        for (String path : List.of("/v1/auth/login", "/api/auth/sign-in/email", "/api/auth/email-otp/verify-email",
                "/api/auth/email-otp/send-verification-otp")) {
            mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("email", owner, "password", secret, "otp", code))))
                    .andExpect(status().isForbidden());
        }
        start();
        idToken = sign(claims().claim("email", owner), signer);
        callback().andExpect(status().isOk()).andExpect(jsonPath("$.activeOrgId").value(orgId));
    }
}
