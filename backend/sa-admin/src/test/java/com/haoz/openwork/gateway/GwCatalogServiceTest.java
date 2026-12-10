package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.gateway.module.catalog.dao.GwUpstreamProviderDao;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwUpstreamProviderEntity;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T5.1 上游模型商加密托管、gwm_* 别名唯一性与跨组织隔离测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
class GwCatalogServiceTest {

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwUpstreamProviderDao providerDao;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldEncryptUpstreamKeyEnforceAliasUniquenessAndIsolateOrgs() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String orgA = "org_gw_a_" + suffix;
        String orgB = "org_gw_b_" + suffix;
        String secretKey = "sk-live-openai-" + suffix;

        try {
            // 1. 组织 A 创建上游提供商：强制 AES-256-GCM 密文落库，VO 零明文/零密文
            GwProviderCreateForm pFormA = new GwProviderCreateForm();
            pFormA.setName("OpenAI Prod");
            pFormA.setProtocolFamily("openai");
            pFormA.setBaseUrl("https://api.openai.com/v1/");
            pFormA.setApiKey(secretKey);

            GwUpstreamProviderVO providerA = catalogService.createProvider(orgA, pFormA);
            assertTrue(providerA.getId().startsWith("ipr_"));
            assertTrue(providerA.getHasApiKey());
            assertEquals("https://api.openai.com/v1", providerA.getBaseUrl());

            GwUpstreamProviderEntity rawEntity = providerDao.selectById(providerA.getId());
            assertNotEquals(secretKey, rawEntity.getApiKeyEnc());
            assertTrue(rawEntity.getApiKeyEnc().startsWith("v"));

            String serializedVo = objectMapper.writeValueAsString(providerA);
            assertFalse(serializedVo.contains(secretKey), "脱敏 VO 绝不能包含明文 API Key");
            assertFalse(serializedVo.contains(rawEntity.getApiKeyEnc()), "脱敏 VO 绝不能包含密文 API Key");

            // 2. 组织 A 注册 gwm_* 模型目录
            GwModelCatalogForm mForm1 = new GwModelCatalogForm();
            mForm1.setProviderId(providerA.getId());
            mForm1.setGatewayModelId("gwm_gpt4o");
            mForm1.setUpstreamModelName("gpt-4o");
            mForm1.setDisplayName("GPT-4o Enterprise");
            mForm1.setInputPricePerMillion(new BigDecimal("2.500000"));
            mForm1.setOutputPricePerMillion(new BigDecimal("10.000000"));
            mForm1.setIsDefault(true);

            GwModelCatalogVO modelA = catalogService.addModel(orgA, mForm1);
            assertEquals("gwm_gpt4o", modelA.getGatewayModelId());
            assertTrue(modelA.getIsDefault());

            // 3. 同组织重复注册相同 gwm_* 别名 -> 409 Conflict
            DenApiException dupEx = assertThrows(DenApiException.class, () -> catalogService.addModel(orgA, mForm1));
            assertEquals(409, dupEx.getHttpStatus());
            assertEquals("model_alias_exists", dupEx.getCode());

            // 4. 组织 B 跨租户隔离：看不到组织 A 的提供商，也不能把模型挂到组织 A 的提供商上
            assertTrue(catalogService.listOrgProviders(orgB, true).isEmpty());
            DenApiException crossOrgEx = assertThrows(DenApiException.class, () -> catalogService.addModel(orgB, mForm1));
            assertEquals(404, crossOrgEx.getHttpStatus());

            // 5. 组织 B 创建自己的提供商并注册同名 gwm_gpt4o -> 允许（唯一约束按组织隔离）
            GwProviderCreateForm pFormB = new GwProviderCreateForm();
            pFormB.setName("Anthropic OrgB");
            pFormB.setProtocolFamily("anthropic");
            pFormB.setBaseUrl("https://api.anthropic.com");
            pFormB.setApiKey("sk-ant-" + suffix);
            GwUpstreamProviderVO providerB = catalogService.createProvider(orgB, pFormB);

            GwModelCatalogForm mFormB = new GwModelCatalogForm();
            mFormB.setProviderId(providerB.getId());
            mFormB.setGatewayModelId("gwm_gpt4o");
            mFormB.setUpstreamModelName("claude-3-7-sonnet");
            mFormB.setDisplayName("Claude 3.7");
            catalogService.addModel(orgB, mFormB);

            List<GwUpstreamProviderVO> listA = catalogService.listOrgProviders(orgA, true);
            assertEquals(1, listA.size());
            assertEquals(1, listA.get(0).getModels().size());

            // 6. 内部解析目标可正确解密明文 Key（仅供网关转发使用）
            GwCatalogService.ResolvedUpstreamTarget resolved = catalogService.resolveUpstreamTarget(orgA, providerA.getId(), "gwm_gpt4o");
            assertEquals(secretKey, resolved.plaintextApiKey());
            assertEquals("gpt-4o", resolved.model().getUpstreamModelName());
        } finally {
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id IN (?, ?)", orgA, orgB);
        }
    }
}
