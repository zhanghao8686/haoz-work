package com.haoz.openwork.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwModelCatalogForm;
import com.haoz.openwork.gateway.module.catalog.domain.form.GwProviderCreateForm;
import com.haoz.openwork.gateway.module.catalog.domain.vo.GwUpstreamProviderVO;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.domain.vo.GwIssuedKeyVO;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.sun.net.httpserver.HttpServer;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T6.1 非阻塞 SSE 流式代理测试（OpenAI + Anthropic 双协议透传、别名替换与密钥替换）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class GwStreamingProxyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private GwCatalogService catalogService;

    @Autowired
    private GwApiKeyService apiKeyService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldStreamOpenAiAndAnthropicWithAliasAndKeyRewrite() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String orgId = "org_proxy_" + suffix;
        String userId = "usr_proxy_" + suffix;
        String openAiUpstreamKey = "sk-real-openai-" + suffix;
        String anthropicUpstreamKey = "sk-real-ant-" + suffix;

        AtomicInteger upstreamCalls = new AtomicInteger(0);
        AtomicReference<String> capturedOpenAiAuth = new AtomicReference<>();
        AtomicReference<String> capturedOpenAiModel = new AtomicReference<>();
        AtomicReference<String> capturedAntKey = new AtomicReference<>();
        AtomicReference<String> capturedAntModel = new AtomicReference<>();

        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockUpstream.createContext("/chat/completions", exchange -> {
            upstreamCalls.incrementAndGet();
            capturedOpenAiAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode reqJson = objectMapper.readTree(reqBody);
            capturedOpenAiModel.set(reqJson.get("model").asText());

            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("data: {\"id\":\"chatcmpl-1\",\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                if (reqJson.path("messages").isEmpty()) return;
                if (reqJson.path("messages").size() == 2) {
                    os.write("data: {\"usage\":{\"prompt_tokens\":\"?\",\"completion_tokens\":1}}\n\n".getBytes(StandardCharsets.UTF_8));
                    return;
                }
                os.write("data: {\"id\":\"chatcmpl-1\",\"choices\":[{\"delta\":{\"content\":\" World\"}}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":8}}\n\n".getBytes(StandardCharsets.UTF_8));
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        });
        mockUpstream.createContext("/v1/messages", exchange -> {
            upstreamCalls.incrementAndGet();
            capturedAntKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode reqJson = objectMapper.readTree(reqBody);
            capturedAntModel.set(reqJson.get("model").asText());

            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":15}}}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write("event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"text\":\"Hi Claude\"}}\n\n".getBytes(StandardCharsets.UTF_8));
                os.write("event: message_delta\ndata: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":9}}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        });
        mockUpstream.start();
        int port = mockUpstream.getAddress().getPort();

        try {
            // 配置 OpenAI 与 Anthropic 两个上游提供商
            GwProviderCreateForm openAiForm = new GwProviderCreateForm();
            openAiForm.setName("Mock OpenAI");
            openAiForm.setProtocolFamily("openai");
            openAiForm.setBaseUrl("http://127.0.0.1:" + port);
            openAiForm.setApiKey(openAiUpstreamKey);
            GwUpstreamProviderVO openAiProvider = catalogService.createProvider(orgId, openAiForm);

            GwModelCatalogForm openAiModel = new GwModelCatalogForm();
            openAiModel.setProviderId(openAiProvider.getId());
            openAiModel.setGatewayModelId("gwm_gpt4o");
            openAiModel.setUpstreamModelName("gpt-4o");
            openAiModel.setDisplayName("GPT-4o");
            catalogService.addModel(orgId, openAiModel);

            GwProviderCreateForm antForm = new GwProviderCreateForm();
            antForm.setName("Mock Anthropic");
            antForm.setProtocolFamily("anthropic");
            antForm.setBaseUrl("http://127.0.0.1:" + port);
            antForm.setApiKey(anthropicUpstreamKey);
            GwUpstreamProviderVO antProvider = catalogService.createProvider(orgId, antForm);

            GwModelCatalogForm antModel = new GwModelCatalogForm();
            antModel.setProviderId(antProvider.getId());
            antModel.setGatewayModelId("gwm_claude");
            antModel.setUpstreamModelName("claude-3-7-sonnet");
            antModel.setDisplayName("Claude 3.7");
            catalogService.addModel(orgId, antModel);

            // 签发组织通用受控网关密钥
            GwIssuedKeyVO issuedKey = apiKeyService.issueKey(orgId, userId, null);

            // 1. OpenAI 流式透传
            MvcResult openAiAsync = mockMvc.perform(post("/api/v1/providers/" + openAiProvider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + issuedKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "model", "gwm_gpt4o",
                                    "stream", true,
                                    "messages", List.of(Map.of("role", "user", "content", "hi"))))))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            String openAiStreamOut = mockMvc.perform(asyncDispatch(openAiAsync))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(openAiStreamOut.contains("Hello"));
            assertTrue(openAiStreamOut.contains("[DONE]"));
            assertEquals("Bearer " + openAiUpstreamKey, capturedOpenAiAuth.get());
            assertEquals("gpt-4o", capturedOpenAiModel.get());

            // 2. Anthropic 流式透传
            MvcResult antAsync = mockMvc.perform(post("/api/v1/providers/" + antProvider.getId() + "/messages")
                            .header("x-api-key", issuedKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "model", "gwm_claude",
                                    "stream", true,
                                    "max_tokens", 128,
                                    "messages", List.of(Map.of("role", "user", "content", "hi"))))))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            String antStreamOut = mockMvc.perform(asyncDispatch(antAsync))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(antStreamOut.contains("Hi Claude"));
            assertEquals(anthropicUpstreamKey, capturedAntKey.get());
            assertEquals("claude-3-7-sonnet", capturedAntModel.get());

            assertEquals(2, upstreamCalls.get());
            // 首帧后断流，缺少用量时必须保留占用。重复同号不得重发。
            String id = "drop_" + suffix;
            var partial = mockMvc.perform(post("/api/v1/providers/" + openAiProvider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + issuedKey.getApiKey()).header("X-Request-Id", id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_gpt4o\",\"stream\":true,\"messages\":[]}"))
                    .andExpect(request().asyncStarted()).andReturn();
            mockMvc.perform(asyncDispatch(partial)).andExpect(status().isOk());
            assertEquals("unknown", jdbcTemplate.queryForObject(
                    "SELECT attempt_state FROM gateway.gw_usage_log WHERE request_id=?", String.class, id));
            mockMvc.perform(post("/api/v1/providers/" + openAiProvider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + issuedKey.getApiKey()).header("X-Request-Id", id)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_gpt4o\",\"stream\":true,\"messages\":[]}"))
                    .andExpect(status().isConflict());
            assertEquals(3, upstreamCalls.get());
            String malformedId = "bad_" + suffix;
            var malformed = mockMvc.perform(post("/api/v1/providers/" + openAiProvider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + issuedKey.getApiKey()).header("X-Request-Id", malformedId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"model\":\"gwm_gpt4o\",\"stream\":true,\"messages\":[{},{}]}"))
                    .andExpect(request().asyncStarted()).andReturn();
            mockMvc.perform(asyncDispatch(malformed)).andExpect(status().isOk());
            assertEquals("unknown", jdbcTemplate.queryForObject(
                    "SELECT attempt_state FROM gateway.gw_usage_log WHERE request_id=?", String.class, malformedId));

            // 非白名单模型不转发。
            mockMvc.perform(post("/api/v1/providers/" + openAiProvider.getId() + "/chat/completions")
                            .header("Authorization", "Bearer " + issuedKey.getApiKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "model", "gwm_unauthorized",
                                    "messages", List.of(Map.of("role", "user", "content", "hi"))))))
                    .andExpect(status().isForbidden());
            assertEquals(4, upstreamCalls.get());
        } finally {
            mockUpstream.stop(0);
            jdbcTemplate.update("DELETE FROM gateway.gw_usage_log WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_api_key WHERE organization_id = ?", orgId);
            jdbcTemplate.update("DELETE FROM gateway.gw_upstream_provider WHERE organization_id = ?", orgId);
        }
    }
}
