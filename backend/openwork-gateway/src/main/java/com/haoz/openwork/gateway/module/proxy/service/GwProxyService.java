package com.haoz.openwork.gateway.module.proxy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.haoz.openwork.gateway.module.route.domain.entity.GwModelRouteEntity;
import com.haoz.openwork.gateway.module.route.service.GwModelRouteService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 模型网关推理转发核心服务：支持 OpenAI Chat Completions 与 Anthropic Messages 原样透传（流式 SSE + 非流式）。
 * 全程零反向依赖控制面数据库，客户端断连时立即中断上游请求释放连接。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@Service
public class GwProxyService {

    private final GwApiKeyService apiKeyService;
    private final GwCatalogService catalogService;
    private final GwModelRouteService modelRouteService;
    private final ObjectProvider<GwQuotaGuard> quotaGuardProvider;
    private final ObjectProvider<GwUsageRecorder> usageRecorderProvider;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public GwProxyService(
            GwApiKeyService apiKeyService,
            GwCatalogService catalogService,
            GwModelRouteService modelRouteService,
            ObjectProvider<GwQuotaGuard> quotaGuardProvider,
            ObjectProvider<GwUsageRecorder> usageRecorderProvider,
            ObjectMapper objectMapper) {
        this.apiKeyService = apiKeyService;
        this.catalogService = catalogService;
        this.modelRouteService = modelRouteService;
        this.quotaGuardProvider = quotaGuardProvider;
        this.usageRecorderProvider = usageRecorderProvider;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * 转发推理请求到上游模型商（protocol: openai 或 anthropic）。
     */
    public ResponseEntity<StreamingResponseBody> forward(
            String rawGwKey,
            String providerId,
            String protocol,
            String upstreamPath,
            String rawRequestBody,
            String requestIdHeader,
            String anthropicVersionHeader) {
        long startMs = System.currentTimeMillis();
        String requestId = StringUtils.hasText(requestIdHeader) ? requestIdHeader.trim() : UlidGenerator.nextId("req_");

        // 1. 实时校验 ow_gw_* 网关密钥（零反向依赖 den 库）
        GwApiKeyService.AuthenticatedKey key = apiKeyService.authenticateKey(rawGwKey);
        if (StringUtils.hasText(key.providerId()) && !key.providerId().equals(providerId)) {
            throw DenApiException.forbidden("当前网关密钥无权访问该提供商");
        }

        // 2. 解析请求 JSON，提取并校验 gwm_* 模型别名
        ObjectNode reqNode = parseJsonObject(rawRequestBody);
        String gatewayModelId = reqNode.hasNonNull("model") ? reqNode.get("model").asText().trim() : "";
        if (!StringUtils.hasText(gatewayModelId)) {
            throw DenApiException.badRequest("model_required", "请求体缺少 model 字段");
        }
        boolean isStream = reqNode.has("stream") && reqNode.get("stream").asBoolean(false);

        // 3. 解析上游目标并检查模型白名单（解密上游 Key 仅保留在本次转发内存）
        GwCatalogService.ResolvedUpstreamTarget target = catalogService.resolveUpstreamTarget(
                key.organizationId(), providerId, gatewayModelId, key.userId());

        // 4. 执行 RPM 与额度拦截（超限时直接抛 429，绝不请求上游）
        GwQuotaGuard guard = quotaGuardProvider.getIfAvailable();
        if (guard != null) {
            guard.checkBeforeForward(key.organizationId(), key.userId());
        }

        // 5. OpenAI 流式默认开启 usage 回传，并构建主上游 + 备用 Fallback 候选链
        if ("openai".equals(protocol) && isStream && !reqNode.has("stream_options")) {
            ObjectNode streamOpts = objectMapper.createObjectNode();
            streamOpts.put("include_usage", true);
            reqNode.set("stream_options", streamOpts);
        }

        List<CandidateTarget> candidates = buildCandidates(key.organizationId(), key.userId(), gatewayModelId, target);
        return executeForwardWithFallback(key, protocol, gatewayModelId, target, candidates, isStream,
                candidate -> candidate.target().provider().getBaseUrl() + upstreamPath,
                candidate -> {
                    ObjectNode copy = reqNode.deepCopy();
                    copy.put("model", candidate.upstreamModelName());
                    return writeBytes(copy);
                },
                requestId, anthropicVersionHeader, startMs);
    }

    /**
     * 转发 Gemini 原生协议推理请求（:generateContent / :streamGenerateContent）。
     */
    public ResponseEntity<StreamingResponseBody> forwardGemini(
            String rawGwKey,
            String providerId,
            String modelAction,
            String rawRequestBody,
            String requestIdHeader) {
        long startMs = System.currentTimeMillis();
        String requestId = StringUtils.hasText(requestIdHeader) ? requestIdHeader.trim() : UlidGenerator.nextId("req_");

        GwApiKeyService.AuthenticatedKey key = apiKeyService.authenticateKey(rawGwKey);
        if (StringUtils.hasText(key.providerId()) && !key.providerId().equals(providerId)) {
            throw DenApiException.forbidden("当前网关密钥无权访问该提供商");
        }
        int colonIdx = modelAction != null ? modelAction.lastIndexOf(':') : -1;
        if (colonIdx <= 0 || colonIdx == modelAction.length() - 1) {
            throw DenApiException.badRequest("invalid_gemini_path", "Gemini 路径格式应为 /models/{gwm_model}:generateContent 或 :streamGenerateContent");
        }
        String gatewayModelId = modelAction.substring(0, colonIdx).trim();
        String action = modelAction.substring(colonIdx + 1).trim();
        if (!"generateContent".equals(action) && !"streamGenerateContent".equals(action)) {
            throw DenApiException.badRequest("unsupported_gemini_action", "仅支持 generateContent 或 streamGenerateContent");
        }
        boolean isStream = "streamGenerateContent".equals(action);

        GwCatalogService.ResolvedUpstreamTarget target = catalogService.resolveUpstreamTarget(
                key.organizationId(), providerId, gatewayModelId, key.userId());

        GwQuotaGuard guard = quotaGuardProvider.getIfAvailable();
        if (guard != null) {
            guard.checkBeforeForward(key.organizationId(), key.userId());
        }

        byte[] rawBytes = rawRequestBody.getBytes(StandardCharsets.UTF_8);
        List<CandidateTarget> candidates = buildCandidates(key.organizationId(), key.userId(), gatewayModelId, target);
        return executeForwardWithFallback(key, "gemini", gatewayModelId, target, candidates, isStream,
                candidate -> candidate.target().provider().getBaseUrl()
                        + "/v1beta/models/" + candidate.upstreamModelName() + ":" + action + (isStream ? "?alt=sse" : ""),
                candidate -> rawBytes,
                requestId, null, startMs);
    }

    /**
     * 组装主上游与 gw_model_route 启用的备用路由有序候选链（去重）。
     */
    private List<CandidateTarget> buildCandidates(
            String organizationId,
            String userId,
            String gatewayModelId,
            GwCatalogService.ResolvedUpstreamTarget primary) {
        List<CandidateTarget> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        int primaryTimeout = primary.provider().getTimeoutMs() != null ? primary.provider().getTimeoutMs() : 120000;
        list.add(new CandidateTarget(primary, primary.model().getUpstreamModelName(), primaryTimeout));
        seen.add(primary.provider().getId() + "::" + primary.model().getUpstreamModelName());

        List<GwModelRouteEntity> routes = modelRouteService.listEnabledRoutes(organizationId, gatewayModelId);
        for (GwModelRouteEntity route : routes) {
            String dedupKey = route.getProviderId() + "::" + route.getUpstreamModelId();
            if (!seen.add(dedupKey)) {
                continue;
            }
            try {
                GwCatalogService.ResolvedUpstreamTarget fb = catalogService.resolveFallbackProvider(
                        organizationId, route.getProviderId(), primary.model(), userId);
                if (fb != null) {
                    int timeout = route.getTimeoutMs() != null && route.getTimeoutMs() > 0 ? route.getTimeoutMs() : 30000;
                    list.add(new CandidateTarget(fb, route.getUpstreamModelId(), timeout));
                }
            } catch (Exception ex) {
                log.warn("Skip unavailable fallback route id={} provider={}: {}", route.getId(), route.getProviderId(), ex.getMessage());
            }
        }
        return list;
    }

    /**
     * 按候选顺序尝试上游转发：在首字节写入客户端前，若遇到连接失败/超时或 5xx/429 则自动无缝切换下一个备用上游。
     */
    private ResponseEntity<StreamingResponseBody> executeForwardWithFallback(
            GwApiKeyService.AuthenticatedKey key,
            String protocol,
            String gatewayModelId,
            GwCatalogService.ResolvedUpstreamTarget primaryTarget,
            List<CandidateTarget> candidates,
            boolean isStream,
            java.util.function.Function<CandidateTarget, String> urlBuilder,
            java.util.function.Function<CandidateTarget, byte[]> bodyBuilder,
            String requestId,
            String anthropicVersionHeader,
            long startMs) {
        CompletableFuture<HttpResponse<InputStream>> winningFuture = null;
        HttpResponse<InputStream> winningResp = null;
        CandidateTarget winningCandidate = null;

        for (int i = 0; i < candidates.size(); i++) {
            CandidateTarget candidate = candidates.get(i);
            boolean hasNext = i < candidates.size() - 1;
            String targetUrl = urlBuilder.apply(candidate);
            byte[] forwardBytes = bodyBuilder.apply(candidate);

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(targetUrl))
                    .timeout(Duration.ofMillis(candidate.timeoutMs()))
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(forwardBytes));

            if ("anthropic".equals(protocol)) {
                reqBuilder.header("x-api-key", candidate.target().plaintextApiKey());
                reqBuilder.header("anthropic-version", StringUtils.hasText(anthropicVersionHeader) ? anthropicVersionHeader : "2023-06-01");
            } else if ("gemini".equals(protocol)) {
                reqBuilder.header("x-goog-api-key", candidate.target().plaintextApiKey());
            } else {
                reqBuilder.header(HttpHeaders.AUTHORIZATION, "Bearer " + candidate.target().plaintextApiKey());
            }
            for (Map.Entry<String, String> entry : candidate.target().extraHeaders().entrySet()) {
                if (StringUtils.hasText(entry.getKey()) && entry.getValue() != null) {
                    reqBuilder.header(entry.getKey(), entry.getValue());
                }
            }

            CompletableFuture<HttpResponse<InputStream>> future = httpClient.sendAsync(
                    reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
            HttpResponse<InputStream> upstreamResp;
            try {
                upstreamResp = future.join();
            } catch (Exception ex) {
                log.warn("Upstream request failed for provider={} model={} (hasFallback={}): {}",
                        candidate.target().provider().getId(), candidate.upstreamModelName(), hasNext, ex.getMessage());
                if (hasNext) {
                    continue;
                }
                throw new DenApiException(502, "upstream_unavailable", "上游大模型服务暂时不可用");
            }

            int statusCode = upstreamResp.statusCode();
            if (hasNext && (statusCode >= 500 || statusCode == 429)) {
                log.warn("Upstream returned HTTP {} for provider={} model={}, switching to fallback route",
                        statusCode, candidate.target().provider().getId(), candidate.upstreamModelName());
                try {
                    upstreamResp.body().close();
                } catch (IOException ignored) {
                }
                continue;
            }

            winningFuture = future;
            winningResp = upstreamResp;
            winningCandidate = candidate;
            break;
        }

        if (winningResp == null || winningCandidate == null) {
            throw new DenApiException(502, "upstream_unavailable", "上游大模型服务暂时不可用");
        }

        final CompletableFuture<HttpResponse<InputStream>> finalFuture = winningFuture;
        final HttpResponse<InputStream> finalResp = winningResp;
        final CandidateTarget finalCandidate = winningCandidate;
        final int statusCode = finalResp.statusCode();
        String upstreamContentType = finalResp.headers()
                .firstValue(HttpHeaders.CONTENT_TYPE)
                .orElse(isStream ? "text/event-stream;charset=UTF-8" : MediaType.APPLICATION_JSON_VALUE);
        if (isStream && upstreamContentType.toLowerCase().startsWith("text/event-stream")
                && !upstreamContentType.toLowerCase().contains("charset")) {
            upstreamContentType = upstreamContentType + ";charset=UTF-8";
        }

        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.set(HttpHeaders.CONTENT_TYPE, upstreamContentType);
        responseHeaders.set("X-Request-Id", requestId);
        responseHeaders.set("X-Gateway-Provider-Id", finalCandidate.target().provider().getId());
        if (isStream) {
            responseHeaders.set(HttpHeaders.CACHE_CONTROL, "no-cache");
            responseHeaders.set("X-Accel-Buffering", "no");
        }

        // 7. 逐帧无缓冲透传给客户端；客户端断连时立刻关闭上游流释放连接
        StreamingResponseBody body = outputStream -> {
            AtomicInteger promptTokens = new AtomicInteger(0);
            AtomicInteger completionTokens = new AtomicInteger(0);
            AtomicInteger cacheReadTokens = new AtomicInteger(0);
            Integer ttftMs = null;

            try (InputStream upstreamIn = finalResp.body()) {
                if (isStream) {
                    byte[] buf = new byte[1024];
                    StringBuilder sseLineBuffer = new StringBuilder();
                    int read;
                    while ((read = upstreamIn.read(buf)) != -1) {
                        if (ttftMs == null) {
                            ttftMs = (int) (System.currentTimeMillis() - startMs);
                        }
                        outputStream.write(buf, 0, read);
                        outputStream.flush();
                        collectSseUsage(sseLineBuffer, new String(buf, 0, read, StandardCharsets.UTF_8),
                                promptTokens, completionTokens, cacheReadTokens);
                    }
                } else {
                    ByteArrayOutputStream fullCopy = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int read;
                    while ((read = upstreamIn.read(buf)) != -1) {
                        outputStream.write(buf, 0, read);
                        fullCopy.write(buf, 0, read);
                    }
                    outputStream.flush();
                    parseUsageFromJson(fullCopy.toString(StandardCharsets.UTF_8),
                            promptTokens, completionTokens, cacheReadTokens);
                }
            } catch (IOException clientAbort) {
                // 客户端主动停止或断开连接，立即取消上游请求释放资源
                finalFuture.cancel(true);
                log.debug("Client disconnected during streaming proxy requestId={}", requestId);
            } finally {
                GwUsageRecorder recorder = usageRecorderProvider.getIfAvailable();
                if (recorder != null) {
                    int latencyMs = (int) (System.currentTimeMillis() - startMs);
                    recorder.recordAsync(new GwUsageRecorder.UsageEvent(
                            requestId,
                            key.organizationId(),
                            key.userId(),
                            key.apiKeyId(),
                            finalCandidate.target().provider().getId(),
                            gatewayModelId,
                            finalCandidate.upstreamModelName(),
                            statusCode,
                            promptTokens.get(),
                            completionTokens.get(),
                            cacheReadTokens.get(),
                            primaryTarget.model().getInputPricePerMillion(),
                            primaryTarget.model().getOutputPricePerMillion(),
                            latencyMs,
                            ttftMs
                    ));
                }
            }
        };

        return ResponseEntity.status(statusCode).headers(responseHeaders).body(body);
    }

    private record CandidateTarget(
            GwCatalogService.ResolvedUpstreamTarget target,
            String upstreamModelName,
            int timeoutMs) {}

    private void collectSseUsage(
            StringBuilder lineBuf,
            String chunk,
            AtomicInteger promptTokens,
            AtomicInteger completionTokens,
            AtomicInteger cacheReadTokens) {
        lineBuf.append(chunk);
        int newlineIdx;
        while ((newlineIdx = lineBuf.indexOf("\n")) >= 0) {
            String line = lineBuf.substring(0, newlineIdx).trim();
            lineBuf.delete(0, newlineIdx + 1);
            if (line.startsWith("data:")) {
                String data = line.substring(5).trim();
                if (!data.isEmpty() && !"[DONE]".equals(data)) {
                    parseUsageFromJson(data, promptTokens, completionTokens, cacheReadTokens);
                }
            }
        }
    }

    private void parseUsageFromJson(
            String jsonText,
            AtomicInteger promptTokens,
            AtomicInteger completionTokens,
            AtomicInteger cacheReadTokens) {
        try {
            JsonNode root = objectMapper.readTree(jsonText);
            // OpenAI 格式：{"usage": {"prompt_tokens": 10, "completion_tokens": 20, "prompt_tokens_details": {"cached_tokens": 5}}}
            JsonNode usage = root.get("usage");
            if (usage != null && usage.isObject()) {
                if (usage.has("prompt_tokens")) {
                    promptTokens.set(usage.get("prompt_tokens").asInt(0));
                }
                if (usage.has("completion_tokens")) {
                    completionTokens.set(usage.get("completion_tokens").asInt(0));
                }
                if (usage.has("prompt_tokens_details") && usage.get("prompt_tokens_details").has("cached_tokens")) {
                    cacheReadTokens.set(usage.get("prompt_tokens_details").get("cached_tokens").asInt(0));
                }
                // Anthropic 非流式 & message_delta 格式：{"usage": {"input_tokens": 10, "output_tokens": 20, "cache_read_input_tokens": 5}}
                if (usage.has("input_tokens")) {
                    promptTokens.set(usage.get("input_tokens").asInt(0));
                }
                if (usage.has("output_tokens")) {
                    completionTokens.set(usage.get("output_tokens").asInt(0));
                }
                if (usage.has("cache_read_input_tokens")) {
                    cacheReadTokens.set(usage.get("cache_read_input_tokens").asInt(0));
                }
            }
            // Anthropic message_start 格式：{"message": {"usage": {"input_tokens": 10, "cache_read_input_tokens": 5}}}
            JsonNode messageUsage = root.path("message").path("usage");
            if (messageUsage.isObject()) {
                if (messageUsage.has("input_tokens")) {
                    promptTokens.set(messageUsage.get("input_tokens").asInt(0));
                }
                if (messageUsage.has("cache_read_input_tokens")) {
                    cacheReadTokens.set(messageUsage.get("cache_read_input_tokens").asInt(0));
                }
            }
            // OpenAI Responses API 流式末尾：{"response":{"usage":{"input_tokens":10,"output_tokens":20,"input_tokens_details":{"cached_tokens":4}}}}
            JsonNode responseUsage = root.path("response").path("usage");
            if (responseUsage.isObject()) {
                if (responseUsage.has("input_tokens")) {
                    promptTokens.set(responseUsage.get("input_tokens").asInt(0));
                }
                if (responseUsage.has("output_tokens")) {
                    completionTokens.set(responseUsage.get("output_tokens").asInt(0));
                }
                if (responseUsage.has("input_tokens_details") && responseUsage.get("input_tokens_details").has("cached_tokens")) {
                    cacheReadTokens.set(responseUsage.get("input_tokens_details").get("cached_tokens").asInt(0));
                }
            }
            // Gemini 原生格式：{"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":34,"cachedContentTokenCount":2}}
            JsonNode geminiUsage = root.path("usageMetadata");
            if (geminiUsage.isObject()) {
                if (geminiUsage.has("promptTokenCount")) {
                    promptTokens.set(geminiUsage.get("promptTokenCount").asInt(0));
                }
                if (geminiUsage.has("candidatesTokenCount")) {
                    completionTokens.set(geminiUsage.get("candidatesTokenCount").asInt(0));
                }
                if (geminiUsage.has("cachedContentTokenCount")) {
                    cacheReadTokens.set(geminiUsage.get("cachedContentTokenCount").asInt(0));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private ObjectNode parseJsonObject(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw DenApiException.badRequest("invalid_json", "请求体不能为空");
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (!(node instanceof ObjectNode obj)) {
                throw DenApiException.badRequest("invalid_json", "请求体必须是 JSON 对象");
            }
            return obj;
        } catch (DenApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_json", "请求体 JSON 格式不正确");
        }
    }

    private byte[] writeBytes(ObjectNode node) {
        try {
            return objectMapper.writeValueAsBytes(node);
        } catch (Exception ex) {
            throw DenApiException.badRequest("invalid_json", "请求体序列化失败");
        }
    }
}
