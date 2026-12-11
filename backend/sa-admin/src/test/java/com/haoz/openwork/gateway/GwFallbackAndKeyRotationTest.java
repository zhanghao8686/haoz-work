package com.haoz.openwork.gateway;

import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.haoz.openwork.gateway.module.route.domain.form.GwModelRouteForm;
import com.haoz.openwork.gateway.module.route.service.GwModelRouteService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import net.lab1024.sa.admin.module.business.openwork.service.MasterKeyRotationService;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证 P5.3：主上游返回 503/429 时在首字节前自动无缝切换备用上游 + 全库主密钥在线轮换服务。
 *
 * @author haoz
 * @date 2026-12-11
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class GwFallbackAndKeyRotationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwModelRouteService routeService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Autowired
    private MasterKeyRotationService masterKeyRotationService;

    @Autowired
    private AesGcmCryptoService cryptoService;

    @Test
    void shouldFallbackToBackupUpstreamOn503AndSupportKeyRotation() throws Exception {
        AtomicInteger primaryHits = new AtomicInteger(0);
        AtomicInteger backupHits = new AtomicInteger(0);

        HttpServer mockPrimary = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockPrimary.createContext("/v1/chat/completions", exchange -> {
            primaryHits.incrementAndGet();
            byte[] resp = "{\"error\":\"overloaded\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        mockPrimary.start();

        HttpServer mockBackup = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockBackup.createContext("/v1/chat/completions", exchange -> {
            backupHits.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(body).contains("\"model\":\"gpt-4o-backup\"");
            byte[] resp = "{\"id\":\"cmpl_fb\",\"choices\":[{\"message\":{\"content\":\"from-backup\"}}],\"usage\":{\"prompt_tokens\":6,\"completion_tokens\":4}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        mockBackup.start();

        try {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            DenOrganizationEntity org = organizationFacade.createOrganization(
                    "p53-" + suffix, "P53 Org", 10, "p53-" + suffix + "@haoz.work", "Owner", "P53Pass123!", 1L);

            GwProviderCreateForm p1Form = new GwProviderCreateForm();
            p1Form.setName("Primary Unstable");
            p1Form.setProtocolFamily("openai");
            p1Form.setBaseUrl("http://127.0.0.1:" + mockPrimary.getAddress().getPort() + "/v1");
            p1Form.setApiKey("sk-primary-key");
            GwUpstreamProviderVO primary = catalogService.createProvider(org.getId(), p1Form);

            GwProviderCreateForm p2Form = new GwProviderCreateForm();
            p2Form.setName("Backup Healthy");
            p2Form.setProtocolFamily("openai");
            p2Form.setBaseUrl("http://127.0.0.1:" + mockBackup.getAddress().getPort() + "/v1");
            p2Form.setApiKey("sk-backup-key");
            GwUpstreamProviderVO backup = catalogService.createProvider(org.getId(), p2Form);

            GwModelCatalogForm modelForm = new GwModelCatalogForm();
            modelForm.setProviderId(primary.getId());
            modelForm.setGatewayModelId("gwm_resilient");
            modelForm.setUpstreamModelName("gpt-4o-primary");
            modelForm.setDisplayName("Resilient Model");
            catalogService.addModel(org.getId(), modelForm);

            GwModelRouteForm fbRoute = new GwModelRouteForm();
            fbRoute.setProviderId(backup.getId());
            fbRoute.setUpstreamModelId("gpt-4o-backup");
            fbRoute.setPriority(20);
            fbRoute.setTimeoutMs(10000);
            fbRoute.setEnabled(true);
            routeService.replaceRoutes(org.getId(), "gwm_resilient", List.of(fbRoute));

            String gwKey = apiKeyService.issueKey(org.getId(), "usr_p53", primary.getId()).getApiKey();
            MvcResult asyncRes = mockMvc.perform(post("/api/v1/providers/" + primary.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + gwKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_resilient\",\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}],\"stream\":false}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            MvcResult finalRes = mockMvc.perform(asyncDispatch(asyncRes))
                    .andExpect(status().isOk())
                    .andReturn();

            assertThat(primaryHits.get()).isEqualTo(1);
            assertThat(backupHits.get()).isEqualTo(1);
            assertThat(finalRes.getResponse().getHeader("X-Gateway-Provider-Id")).isEqualTo(backup.getId());
            assertThat(finalRes.getResponse().getContentAsString()).contains("from-backup");

            // 验证主密钥轮换服务可幂等执行并返回 6 张表统计
            MasterKeyRotationService.RotationResultVO rot = masterKeyRotationService.rotateAllEncryptedSecrets();
            assertThat(rot.getTargetKeyVersion()).isEqualTo("v" + cryptoService.getCurrentVersion());
            assertThat(rot.getRotatedByTable()).containsKeys(
                    "den.den_managed_resource",
                    "den.den_mcp_connection",
                    "den.den_mcp_credential",
                    "den.den_sso_provider",
                    "gateway.gw_upstream_provider",
                    "gateway.gw_member_provider_credential"
            );
        } finally {
            mockPrimary.stop(0);
            mockBackup.stop(0);
        }
    }
}
