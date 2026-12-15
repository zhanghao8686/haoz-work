package com.haoz.openwork.den.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.gateway.module.catalog.dao.GwUpstreamProviderDao;
import com.haoz.openwork.gateway.module.catalog.domain.entity.GwUpstreamProviderEntity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 知识库外部 AI 模型调用客户端（复用 gateway 上游提供商与 AES-256-GCM 加密凭据）。
 * 负责 OpenAI 兼容 /v1/embeddings、/v1/rerank 以及 QA/图谱/SQL 所用聊天补全调用，
 * 任一外部接口未配置或暂不可用时优雅降级不阻断主流程。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbEmbeddingClient {

    private final GwUpstreamProviderDao providerDao;
    private final AesGcmCryptoService cryptoService;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /**
     * 调用 OpenAI 兼容 /v1/embeddings 生成单条文本向量；未配置或调用失败返回 empty 供降级。
     */
    public Optional<float[]> embed(String organizationId, String providerId, String model, String text) {
        if (!StringUtils.hasText(providerId) || !StringUtils.hasText(model) || !StringUtils.hasText(text)) {
            return Optional.empty();
        }
        GwUpstreamProviderEntity provider = resolveProvider(organizationId, providerId);
        if (provider == null) {
            return Optional.empty();
        }
        try {
            String apiKey = decryptKey(provider);
            String endpoint = buildEndpoint(provider.getBaseUrl(), "/embeddings");
            String trimmed = text.length() > 6000 ? text.substring(0, 6000) : text;
            Map<String, Object> payload = Map.of("model", model.trim(), "input", trimmed);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(25))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("Embedding API returned HTTP {} for model {}", resp.statusCode(), model);
                return Optional.empty();
            }
            JsonNode vecNode = objectMapper.readTree(resp.body()).path("data").path(0).path("embedding");
            if (!vecNode.isArray() || vecNode.isEmpty()) {
                return Optional.empty();
            }
            float[] vec = new float[vecNode.size()];
            for (int i = 0; i < vecNode.size(); i++) {
                vec[i] = (float) vecNode.get(i).asDouble();
            }
            return Optional.of(vec);
        } catch (Exception ex) {
            log.warn("Embedding call failed for model {}: {}", model, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 可选调用兼容 /v1/rerank 的精排服务；返回 index -> relevance_score 映射。
     */
    public Optional<Map<Integer, Double>> rerank(
            String organizationId, String providerId, String model, String query, List<String> documents) {
        if (!StringUtils.hasText(providerId) || !StringUtils.hasText(model) || documents == null || documents.isEmpty()) {
            return Optional.empty();
        }
        GwUpstreamProviderEntity provider = resolveProvider(organizationId, providerId);
        if (provider == null) {
            return Optional.empty();
        }
        try {
            String apiKey = decryptKey(provider);
            String endpoint = buildEndpoint(provider.getBaseUrl(), "/rerank");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model.trim());
            payload.put("query", query);
            payload.put("documents", documents);
            payload.put("top_n", documents.size());
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return Optional.empty();
            }
            JsonNode results = objectMapper.readTree(resp.body()).path("results");
            if (!results.isArray()) {
                return Optional.empty();
            }
            Map<Integer, Double> scores = new LinkedHashMap<>();
            for (JsonNode item : results) {
                scores.put(item.path("index").asInt(), item.path("relevance_score").asDouble());
            }
            return Optional.of(scores);
        } catch (Exception ex) {
            log.warn("Rerank call failed for model {}: {}", model, ex.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 调用组织第一个可用 OpenAI 兼容提供商执行结构化 JSON 对话（用于 QA 问答对提取、图谱/指标抽取与 Text-to-SQL）。
     */
    public Optional<String> completeChat(String organizationId, String preferredModel, String systemPrompt, String userPrompt) {
        List<GwUpstreamProviderEntity> providers = providerDao.selectList(
                new LambdaQueryWrapper<GwUpstreamProviderEntity>()
                        .eq(GwUpstreamProviderEntity::getOrganizationId, organizationId)
                        .eq(GwUpstreamProviderEntity::getEnabledFlag, true));
        if (providers.isEmpty()) {
            return Optional.empty();
        }
        GwUpstreamProviderEntity provider = providers.get(0);
        String model = StringUtils.hasText(preferredModel) ? preferredModel.trim() : "deepseek-chat";
        try {
            String apiKey = decryptKey(provider);
            String endpoint = buildEndpoint(provider.getBaseUrl(), "/chat/completions");
            List<Map<String, String>> messages = new ArrayList<>();
            if (StringUtils.hasText(systemPrompt)) {
                messages.add(Map.of("role", "system", "content", systemPrompt));
            }
            messages.add(Map.of("role", "user", "content", userPrompt));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", model);
            payload.put("temperature", 0.2);
            payload.put("messages", messages);

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("Chat completion returned HTTP {} for model {}", resp.statusCode(), model);
                return Optional.empty();
            }
            String content = objectMapper.readTree(resp.body())
                    .path("choices").path(0).path("message").path("content").asText(null);
            return Optional.ofNullable(content);
        } catch (Exception ex) {
            log.warn("Chat completion failed for model {}: {}", model, ex.getMessage());
            return Optional.empty();
        }
    }

    private GwUpstreamProviderEntity resolveProvider(String organizationId, String providerId) {
        GwUpstreamProviderEntity p = providerDao.selectById(providerId);
        if (p == null || !organizationId.equals(p.getOrganizationId()) || !Boolean.TRUE.equals(p.getEnabledFlag())) {
            return null;
        }
        return p;
    }

    private String decryptKey(GwUpstreamProviderEntity provider) {
        if (!StringUtils.hasText(provider.getApiKeyEnc())) {
            return "";
        }
        return cryptoService.decrypt(provider.getApiKeyEnc());
    }

    private String buildEndpoint(String baseUrl, String suffix) {
        String base = baseUrl.trim().replaceAll("/+$", "");
        if (base.endsWith("/v1")) {
            return base + suffix;
        }
        return base + "/v1" + suffix;
    }
}
