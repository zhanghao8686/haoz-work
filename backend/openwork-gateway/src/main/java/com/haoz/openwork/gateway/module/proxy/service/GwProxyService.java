package com.haoz.openwork.gateway.module.proxy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.gateway.api.GatewayInferenceFacade;
import com.haoz.openwork.gateway.module.catalog.service.GwCatalogService;
import com.haoz.openwork.gateway.module.key.service.GwApiKeyService;
import com.haoz.openwork.gateway.module.route.domain.entity.GwModelRouteEntity;
import com.haoz.openwork.gateway.module.route.service.GwModelRouteService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
public class GwProxyService implements GatewayInferenceFacade {

    private final GwApiKeyService apiKeyService;
    private final GwCatalogService catalogService;
    private final GwModelRouteService modelRouteService;
    private final GwUsageRecorder recorder;
    private final long maxBillableTokens;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public GwProxyService(
            GwApiKeyService apiKeyService,
            GwCatalogService catalogService,
            GwModelRouteService modelRouteService,
            GwUsageRecorder recorder,
            @Value("${openwork.gateway.max-billable-tokens:0}") long maxBillableTokens,
            ObjectMapper objectMapper) {
        this.apiKeyService = apiKeyService;
        this.catalogService = catalogService;
        this.modelRouteService = modelRouteService;
        this.recorder = recorder;
        this.maxBillableTokens = maxBillableTokens;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** 在原目录、路由、额度服务内完成受管调用；仅首个未成功的 HTTP 尝试可切换。 */
    @Override
    public Optional<Result> infer(Call call, Map<String, Object> inputs) {
        if (!"knowledge".equals(call.dataClass()) || !StringUtils.hasText(call.user())
                || !StringUtils.hasText(call.role())) return Optional.empty();
        var targets = new java.util.LinkedHashMap<Target, Integer>();
        targets.put(call.primary(), Integer.MAX_VALUE);
        for (var route : modelRouteService.listEnabledRoutes(call.org(), call.primary().alias())) {
            call.backups().stream().filter(t -> route.getProviderId().equals(t.providerId())
                    && route.getUpstreamModelId().equals(t.model()))
                    .forEach(t -> targets.putIfAbsent(t, route.getTimeoutMs() == null ? 30000 : route.getTimeoutMs()));
        }
        boolean attempted = false;
        for (var approved : targets.keySet()) {
            call.recheck().run();
            GwCatalogService.ResolvedUpstreamTarget target;
            try {
                target = catalogService.resolveUpstreamTarget(call.org(), approved.providerId(), approved.alias(),
                        call.user(), call.role());
            } catch (DenApiException denied) {
                if (!attempted) return Optional.empty();
                continue;
            }
            var provider = target.provider();
            var model = target.model();
            if (!"openai".equals(provider.getProtocolFamily()) || !approved.model().equals(model.getUpstreamModelName())
                    || !approved.baseUrl().equals(provider.getBaseUrl())
                    || !approved.alias().equals(model.getGatewayModelId())
                    || !"org_api_key".equals(provider.getAuthMode())) {
                if (!attempted) return Optional.empty();
                continue;
            }
            String base = approved.baseUrl().replaceAll("/+$", "");
            URI uri = URI.create(base + (base.endsWith("/v1") ? "" : "/v1") + call.purpose().path());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()))) {
                throw DenApiException.forbidden("模型目的地不安全");
            }
            ObjectNode payload = objectMapper.valueToTree(inputs);
            payload.put("model", approved.model());
            String requestId = UlidGenerator.nextId("req_");
            int timeout = provider.getTimeoutMs() != null && provider.getTimeoutMs() > 0 ? provider.getTimeoutMs() : 30000;
            timeout = Math.min(timeout, targets.get(approved));
            var request = HttpRequest.newBuilder(uri)
                    .header("Authorization", "Bearer " + target.plaintextApiKey())
                    .header("Content-Type", "application/json").header("X-Request-Id", requestId)
                    .timeout(Duration.ofMillis(timeout)).POST(HttpRequest.BodyPublishers.ofByteArray(writeBytes(payload))).build();
            var attempt = new GwUsageRecorder.Attempt(new GwUsageRecorder.UsageEvent(requestId, call.org(), call.user(), null,
                    provider.getId(), approved.alias(), approved.model(), 0, 0, 0, 0, model.getInputPricePerMillion(),
                    model.getOutputPricePerMillion(), 0, null), call.purpose().name().toLowerCase(Locale.ROOT),
                    call.turnId(), maxBillableTokens);
            var result = invokeApproved(call, request, attempt, timeout);
            attempted = true;
            if (result != null) return Optional.of(result);
        }
        throw unavailable();
    }

    /** 发出后即使取消、断流或超时也保留占用，只有明确未发出的请求可释放。 */
    private Result invokeApproved(Call call, HttpRequest request, GwUsageRecorder.Attempt attempt, int timeout) {
        if (!recorder.reserve(attempt)) throw DenApiException.conflict("duplicate_request", "请求已受理");
        long start = System.nanoTime();
        int status = 0, input = -1, output = -1;
        String state = "released";
        var dispatched = new java.util.concurrent.atomic.AtomicReference<CompletableFuture<HttpResponse<byte[]>>>();
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            call.dispatch().accept(() -> {
                if (!Instant.now().isBefore(call.deadline())) throw new DenApiException(504, "timeout", "模型响应超时");
                dispatched.set(httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()));
            });
            long remaining = Math.min(timeout, Duration.between(Instant.now(), call.deadline()).toMillis());
            if (remaining <= 0) throw new TimeoutException();
            state = "unknown";
            var response = dispatched.get().get(remaining, TimeUnit.MILLISECONDS);
            status = response.statusCode();
            boolean retryable = status == 429 || status >= 500;
            JsonNode body;
            try {
                body = objectMapper.readTree(response.body());
            } catch (IOException invalid) {
                if (retryable) return null;
                throw unavailable();
            }
            if (body != null) {
                var usage = body.path("usage");
                input = GwUsageRecorder.tokens(usage.get("prompt_tokens"));
                output = !"/chat/completions".equals(call.purpose().path()) && !usage.has("completion_tokens")
                        ? 0 : GwUsageRecorder.tokens(usage.get("completion_tokens"));
                if (input >= 0 && output >= 0) state = "settled";
            }
            if (retryable) return null;
            if (status < 200 || status >= 300 || body == null || !body.isObject()) throw unavailable();
            call.recheck().run();
            return new Result(attempt.event().requestId(), attempt.event().upstreamModelName(), body);
        } catch (InterruptedException stopped) {
            throw new DenApiException(409, "cancelled", "调用已停止");
        } catch (TimeoutException timedOut) {
            throw new DenApiException(504, "timeout", "模型响应超时");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof java.net.http.HttpTimeoutException) {
                throw new DenApiException(504, "timeout", "模型响应超时");
            }
            return null;
        } finally {
            var future = dispatched.get();
            if (future != null && !future.isDone()) future.cancel(true);
            if (future != null && "released".equals(state)) state = "unknown";
            int elapsed = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            recorder.finish(attempt.response(status, input, output, 0, elapsed, null), state);
        }
    }

    /** 不回显供应商错误和返回正文。 */
    private DenApiException unavailable() {
        return new DenApiException(503, "upstream_unavailable", "模型暂不可用");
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

        // 流式默认要求用量回执，限频与预占在每次实际发出前执行。
        if ("openai".equals(protocol) && isStream && !reqNode.has("stream_options")) {
            ObjectNode streamOpts = objectMapper.createObjectNode();
            streamOpts.put("include_usage", true);
            reqNode.set("stream_options", streamOpts);
        }

        List<CandidateTarget> candidates = buildCandidates(key.organizationId(), key.userId(), gatewayModelId, target);
        return executeForwardWithFallback(key, protocol, gatewayModelId, candidates, isStream,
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

        byte[] rawBytes = rawRequestBody.getBytes(StandardCharsets.UTF_8);
        List<CandidateTarget> candidates = buildCandidates(key.organizationId(), key.userId(), gatewayModelId, target);
        return executeForwardWithFallback(key, "gemini", gatewayModelId, candidates, isStream,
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
                log.warn("跳过不可用备用路由，路由={} 提供商={}", route.getId(), route.getProviderId());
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
        GwUsageRecorder.Attempt winningAttempt = null;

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

            HttpRequest request = reqBuilder.build();
            String attemptId = i == 0 ? requestId : UlidGenerator.nextId("req_");
            var model = candidate.target().model();
            // 备用路由只提供了目标名，不能把主模型单价当成备用价格。
            var attempt = new GwUsageRecorder.Attempt(new GwUsageRecorder.UsageEvent(attemptId,
                    key.organizationId(), key.userId(), key.apiKeyId(), candidate.target().provider().getId(),
                    gatewayModelId, candidate.upstreamModelName(), 0, 0, 0, 0,
                    i == 0 ? model.getInputPricePerMillion() : null,
                    i == 0 ? model.getOutputPricePerMillion() : null, 0, null), "external", null, maxBillableTokens);
            if (!recorder.reserve(attempt)) {
                throw DenApiException.conflict("duplicate_request", "请求已受理，请核对原请求状态");
            }
            CompletableFuture<HttpResponse<InputStream>> future;
            HttpResponse<InputStream> upstreamResp;
            try {
                future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
                upstreamResp = future.join();
            } catch (Exception ex) {
                recorder.finish(attempt, ex instanceof IllegalArgumentException ? "released" : "unknown");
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
                recorder.finish(attempt.response(statusCode, 0, 0, 0, (int) (System.currentTimeMillis() - startMs), null), "unknown");
                continue;
            }

            winningFuture = future;
            winningResp = upstreamResp;
            winningCandidate = candidate;
            winningAttempt = attempt;
            break;
        }

        if (winningResp == null || winningCandidate == null) {
            throw new DenApiException(502, "upstream_unavailable", "上游大模型服务暂时不可用");
        }

        final CompletableFuture<HttpResponse<InputStream>> finalFuture = winningFuture;
        final HttpResponse<InputStream> finalResp = winningResp;
        final CandidateTarget finalCandidate = winningCandidate;
        final GwUsageRecorder.Attempt finalAttempt = winningAttempt;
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
        responseHeaders.set("X-Request-Id", finalAttempt.event().requestId());
        responseHeaders.set("X-Gateway-Provider-Id", finalCandidate.target().provider().getId());
        if (isStream) {
            responseHeaders.set(HttpHeaders.CACHE_CONTROL, "no-cache");
            responseHeaders.set("X-Accel-Buffering", "no");
        }

        // 7. 逐帧无缓冲透传给客户端；客户端断连时立刻关闭上游流释放连接
        StreamingResponseBody body = outputStream -> {
            AtomicInteger promptTokens = new AtomicInteger(-1);
            AtomicInteger completionTokens = new AtomicInteger(-1);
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
                        collectSseUsage(sseLineBuffer, new String(buf, 0, read, StandardCharsets.UTF_8),
                                promptTokens, completionTokens, cacheReadTokens);
                        outputStream.write(buf, 0, read);
                        outputStream.flush();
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
                int latencyMs = (int) (System.currentTimeMillis() - startMs);
                recorder.finish(finalAttempt.response(statusCode, promptTokens.get(), completionTokens.get(),
                        cacheReadTokens.get(), latencyMs, ttftMs), "settled");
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
                    promptTokens.set(GwUsageRecorder.tokens(usage.get("prompt_tokens")));
                }
                if (usage.has("completion_tokens")) {
                    completionTokens.set(GwUsageRecorder.tokens(usage.get("completion_tokens")));
                }
                if (usage.has("prompt_tokens_details") && usage.get("prompt_tokens_details").has("cached_tokens")) {
                    cacheReadTokens.set(usage.get("prompt_tokens_details").get("cached_tokens").asInt(0));
                }
                // Anthropic 非流式 & message_delta 格式：{"usage": {"input_tokens": 10, "output_tokens": 20, "cache_read_input_tokens": 5}}
                if (usage.has("input_tokens")) {
                    promptTokens.set(GwUsageRecorder.tokens(usage.get("input_tokens")));
                }
                if (usage.has("output_tokens")) {
                    completionTokens.set(GwUsageRecorder.tokens(usage.get("output_tokens")));
                }
                if (usage.has("cache_read_input_tokens")) {
                    cacheReadTokens.set(usage.get("cache_read_input_tokens").asInt(0));
                }
            }
            // Anthropic message_start 格式：{"message": {"usage": {"input_tokens": 10, "cache_read_input_tokens": 5}}}
            JsonNode messageUsage = root.path("message").path("usage");
            if (messageUsage.isObject()) {
                if (messageUsage.has("input_tokens")) {
                    promptTokens.set(GwUsageRecorder.tokens(messageUsage.get("input_tokens")));
                }
                if (messageUsage.has("cache_read_input_tokens")) {
                    cacheReadTokens.set(messageUsage.get("cache_read_input_tokens").asInt(0));
                }
            }
            // OpenAI Responses API 流式末尾：{"response":{"usage":{"input_tokens":10,"output_tokens":20,"input_tokens_details":{"cached_tokens":4}}}}
            JsonNode responseUsage = root.path("response").path("usage");
            if (responseUsage.isObject()) {
                if (responseUsage.has("input_tokens")) {
                    promptTokens.set(GwUsageRecorder.tokens(responseUsage.get("input_tokens")));
                }
                if (responseUsage.has("output_tokens")) {
                    completionTokens.set(GwUsageRecorder.tokens(responseUsage.get("output_tokens")));
                }
                if (responseUsage.has("input_tokens_details") && responseUsage.get("input_tokens_details").has("cached_tokens")) {
                    cacheReadTokens.set(responseUsage.get("input_tokens_details").get("cached_tokens").asInt(0));
                }
            }
            // Gemini 原生格式：{"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":34,"cachedContentTokenCount":2}}
            JsonNode geminiUsage = root.path("usageMetadata");
            if (geminiUsage.isObject()) {
                if (geminiUsage.has("promptTokenCount")) {
                    promptTokens.set(GwUsageRecorder.tokens(geminiUsage.get("promptTokenCount")));
                }
                if (geminiUsage.has("candidatesTokenCount")) {
                    completionTokens.set(GwUsageRecorder.tokens(geminiUsage.get("candidatesTokenCount")));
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
