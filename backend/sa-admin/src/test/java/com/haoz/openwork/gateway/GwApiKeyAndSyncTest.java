package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.TokenHashUtil;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.dao.GwApiKeyDao;
import com.haoz.openwork.gateway.module.key.domain.entity.GwApiKeyEntity;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T5.2 客户端模型目录同步、ow_gw_* 签发与成员撤权联动测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class GwApiKeyAndSyncTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Autowired
    private GwApiKeyDao apiKeyDao;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldSyncProvidersIssueHashedKeyAndRevokeOnMemberRemoval() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "gw-owner-" + suffix + "@haoz.test";
        String memberEmail = "gw-mem-" + suffix + "@haoz.test";
        String upstreamSecret = "sk-upstream-secret-" + suffix;

        DenOrganizationEntity org = orgService.createOrganization("gw-sync-" + suffix, "网关同步组织-" + suffix, 10, ownerEmail, "Owner", "Pass123456!", 1L);
        String inv = orgService.inviteMember(org.getId(), memberEmail, "member", "owner");
        DenOrganizationMemberEntity member = orgService.acceptInvite(inv, "Member", "Pass123456!");

        GwProviderCreateForm pForm = new GwProviderCreateForm();
        pForm.setName("Corp OpenAI");
        pForm.setProtocolFamily("openai");
        pForm.setBaseUrl("https://api.openai.com/v1");
        pForm.setApiKey(upstreamSecret);
        GwUpstreamProviderVO provider = catalogService.createProvider(org.getId(), pForm);

        GwModelCatalogForm mForm = new GwModelCatalogForm();
        mForm.setProviderId(provider.getId());
        mForm.setGatewayModelId("gwm_gpt4o_mini");
        mForm.setUpstreamModelName("gpt-4o-mini");
        mForm.setDisplayName("GPT-4o Mini");
        catalogService.addModel(org.getId(), mForm);

        try {
            // 1. 成员登录
            String loginBody = mockMvc.perform(post("/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", memberEmail, "password", "Pass123456!"))))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String token = objectMapper.readTree(loginBody).get("token").asText();

            // 2. 拉取 /v1/llm-providers 与 /v1/inference-providers?scope=usable（零上游明文 Key）
            String providersBody = mockMvc.perform(get("/v1/inference-providers?scope=usable")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.providers.length()").value(1))
                    .andExpect(jsonPath("$.providers[0].id").value(provider.getId()))
                    .andExpect(jsonPath("$.providers[0].models[0].gatewayModelId").value("gwm_gpt4o_mini"))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(providersBody.contains(upstreamSecret), "模型目录同步绝不能泄露上游 Key");

            // 3. 连接提供商签发 ow_gw_* 网关密钥
            String connectBody = mockMvc.perform(get("/v1/llm-providers/" + provider.getId() + "/connect")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.providerId").value(provider.getId()))
                    .andExpect(jsonPath("$.baseUrl").value("http://localhost/api/v1/providers/" + provider.getId()))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(connectBody.contains(upstreamSecret));

            JsonNode connectJson = objectMapper.readTree(connectBody);
            String rawGwKey = connectJson.get("apiKey").asText();
            assertTrue(rawGwKey.startsWith("ow_gw_"));

            // 4. 校验库里只存 SHA-256 哈希，且 Redis 缓存命中、鉴权通过
            String keyHash = TokenHashUtil.sha256Hex(rawGwKey);
            assertNotNull(redisTemplate.opsForValue().get(GwApiKeyService.CACHE_KEY_PREFIX + keyHash));
            GwApiKeyService.AuthenticatedKey authKey = apiKeyService.authenticateKey(rawGwKey);
            assertEquals(org.getId(), authKey.organizationId());
            assertEquals(member.getUserId(), authKey.userId());

            // 5. 控制面撤销该成员 -> 自动联动 GatewayKeyFacade 吊销密钥并清 Redis 缓存
            orgService.revokeMember(org.getId(), member.getUserId());

            GwApiKeyEntity dbKey = apiKeyDao.selectById(authKey.apiKeyId());
            assertEquals("revoked", dbKey.getStatus());
            assertNull(redisTemplate.opsForValue().get(GwApiKeyService.CACHE_KEY_PREFIX + keyHash));

            // 模拟旧登录请求的缓存迟到，数据库里的撤销仍然优先。
            redisTemplate.opsForValue().set(GwApiKeyService.CACHE_KEY_PREFIX + keyHash, objectMapper.writeValueAsString(authKey),
                    java.time.Duration.ofSeconds(10));
            try {
                DenApiException revokedEx = assertThrows(DenApiException.class, () -> apiKeyService.authenticateKey(rawGwKey));
                assertEquals(401, revokedEx.getHttpStatus());
            } finally {
                redisTemplate.delete(GwApiKeyService.CACHE_KEY_PREFIX + keyHash);
            }
        } finally {
            jdbcTemplate.update("DELETE FROM gateway.gw_api_key WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id = ?", org.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?)", ownerEmail, memberEmail);
        }
    }
}
