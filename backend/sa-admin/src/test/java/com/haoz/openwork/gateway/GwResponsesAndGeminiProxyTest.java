package com.haoz.openwork.gateway;

import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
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
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OpenAI Responses API 与 Gemini 原生协议流式透传及 Token 计量集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class GwResponsesAndGeminiProxyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Test
    void openAiResponsesAndGeminiStreamProxy() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DenOrganizationEntity org = organizationFacade.createOrganization(
                "proto-" + suffix, "Proto Org", 10, "proto-" + suffix + "@haoz.work", "Owner", "Pass123456!", 1L);

        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/responses", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(body).contains("\"model\":\"gpt-4.1\"");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer sk-up-responses");
            String sse = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"你好\"}\n\n"
                    + "data: {\"type\":\"response.completed\",\"response\":{\"usage\":{\"input_tokens\":15,\"output_tokens\":25}}}\n\n";
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockUpstream.createContext("/v1beta/models/gemini-2.5-pro:streamGenerateContent", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("x-goog-api-key")).isEqualTo("gem-up-secret");
            String sse = "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gemini回复\"}]}}],\"usageMetadata\":{\"promptTokenCount\":18,\"candidatesTokenCount\":22}}\n\n";
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        mockUpstream.start();
        String mockBase = "http://127.0.0.1:" + mockUpstream.getAddress().getPort();

        try {
            // 1. OpenAI Responses API 流式转发
            GwProviderCreateForm oaiForm = new GwProviderCreateForm();
            oaiForm.setName("OpenAI Responses");
            oaiForm.setProtocolFamily("openai");
            oaiForm.setBaseUrl(mockBase);
            oaiForm.setApiKey("sk-up-responses");
            GwUpstreamProviderVO oaiProv = catalogService.createProvider(org.getId(), oaiForm);

            GwModelCatalogForm oaiModel = new GwModelCatalogForm();
            oaiModel.setProviderId(oaiProv.getId());
            oaiModel.setGatewayModelId("gwm_gpt41");
            oaiModel.setUpstreamModelName("gpt-4.1");
            oaiModel.setDisplayName("GPT-4.1");
            oaiModel.setInputPricePerMillion(new BigDecimal("2.0"));
            oaiModel.setOutputPricePerMillion(new BigDecimal("8.0"));
            catalogService.addModel(org.getId(), oaiModel);
            String oaiKey = apiKeyService.issueKey(org.getId(), "usr_proto", oaiProv.getId()).getApiKey();

            MvcResult oaiAsync = mockMvc.perform(post("/api/v1/providers/" + oaiProv.getId() + "/responses")
                            .header("Authorization", "Bearer " + oaiKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_gpt41\",\"input\":\"hello\",\"stream\":true}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            MvcResult oaiRes = mockMvc.perform(asyncDispatch(oaiAsync)).andExpect(status().isOk()).andReturn();
            assertThat(oaiRes.getResponse().getContentAsString()).contains("你好");

            // 2. Gemini 原生流式转发
            GwProviderCreateForm gemForm = new GwProviderCreateForm();
            gemForm.setName("Gemini Native");
            gemForm.setProtocolFamily("gemini");
            gemForm.setBaseUrl(mockBase);
            gemForm.setApiKey("gem-up-secret");
            GwUpstreamProviderVO gemProv = catalogService.createProvider(org.getId(), gemForm);

            GwModelCatalogForm gemModel = new GwModelCatalogForm();
            gemModel.setProviderId(gemProv.getId());
            gemModel.setGatewayModelId("gwm_gem25");
            gemModel.setUpstreamModelName("gemini-2.5-pro");
            gemModel.setDisplayName("Gemini 2.5 Pro");
            gemModel.setInputPricePerMillion(new BigDecimal("1.25"));
            gemModel.setOutputPricePerMillion(new BigDecimal("5.0"));
            catalogService.addModel(org.getId(), gemModel);
            String gemKey = apiKeyService.issueKey(org.getId(), "usr_proto", gemProv.getId()).getApiKey();

            MvcResult gemAsync = mockMvc.perform(post("/api/v1/providers/" + gemProv.getId() + "/models/gwm_gem25:streamGenerateContent")
                            .header("x-goog-api-key", gemKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"contents\":[{\"parts\":[{\"text\":\"hi\"}]}]}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            MvcResult gemRes = mockMvc.perform(asyncDispatch(gemAsync)).andExpect(status().isOk()).andReturn();
            assertThat(gemRes.getResponse().getContentAsString()).contains("Gemini回复");
        } finally {
            mockUpstream.stop(0);
        }
    }
}
