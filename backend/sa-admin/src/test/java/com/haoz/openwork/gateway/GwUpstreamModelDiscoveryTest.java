package com.haoz.openwork.gateway;

import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwDiscoveredModelVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogFacade;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证从上游 OpenAI 兼容提供商（如 DeepSeek）自动拉取模型列表与一键批量导入能力。
 *
 * @author haoz
 * @date 2026-12-11
 */
@SpringBootTest(classes = AdminApplication.class)
@ActiveProfiles("dev")
class GwUpstreamModelDiscoveryTest {

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private GwCatalogFacade catalogFacade;

    @Test
    void shouldDiscoverAndBatchImportUpstreamModels() throws Exception {
        HttpServer mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/models", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer sk-ds-test");
            byte[] resp = "{\"object\":\"list\",\"data\":[{\"id\":\"deepseek-chat\"},{\"id\":\"deepseek-reasoner\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        mockServer.start();

        try {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            DenOrganizationEntity org = organizationFacade.createOrganization(
                    "disc-" + suffix, "Discovery Org", 10, "disc-" + suffix + "@haoz.work", "Owner", "Pass123456!", 1L);

            GwProviderCreateForm form = new GwProviderCreateForm();
            form.setName("DeepSeek Mock");
            form.setProtocolFamily("openai_compat");
            form.setBaseUrl("http://127.0.0.1:" + mockServer.getAddress().getPort());
            form.setApiKey("sk-ds-test");
            GwUpstreamProviderVO provider = catalogFacade.createProvider(org.getId(), form);

            List<GwDiscoveredModelVO> discovered = catalogFacade.discoverUpstreamModels(org.getId(), provider.getId());
            assertThat(discovered).hasSize(2);
            assertThat(discovered.get(0).getUpstreamModelName()).isEqualTo("deepseek-chat");
            assertThat(discovered.get(0).getSuggestedGatewayModelId()).isEqualTo("gwm_deepseek_chat");
            assertThat(discovered.get(0).getAlreadyAdded()).isFalse();

            List<GwModelCatalogForm> toImport = discovered.stream().map(d -> {
                GwModelCatalogForm f = new GwModelCatalogForm();
                f.setGatewayModelId(d.getSuggestedGatewayModelId());
                f.setUpstreamModelName(d.getUpstreamModelName());
                f.setDisplayName(d.getDisplayName());
                return f;
            }).toList();

            List<GwModelCatalogVO> imported = catalogFacade.batchAddModels(org.getId(), provider.getId(), toImport);
            assertThat(imported).hasSize(2);

            // 再次探测时应标记 alreadyAdded=true
            List<GwDiscoveredModelVO> afterImport = catalogFacade.discoverUpstreamModels(org.getId(), provider.getId());
            assertThat(afterImport).allMatch(GwDiscoveredModelVO::getAlreadyAdded);
        } finally {
            mockServer.stop(0);
        }
    }
}
