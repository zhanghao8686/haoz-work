package com.haoz.openwork.gateway.module.proxy.controller;

import com.haoz.openwork.gateway.module.proxy.service.GwProxyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * AI 模型网关推理转发入口控制器（支持 OpenAI Chat Completions 与 Anthropic Messages 流式/非流式原样透传）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@RestController
@RequestMapping("/api/v1/providers/{providerId}")
@RequiredArgsConstructor
public class GwProxyController {

    private final GwProxyService proxyService;

    /**
     * OpenAI 兼容对话推理接口：替换 gwm_* 别名与上游 API Key，逐帧透传 SSE 流或非流式 JSON。
     */
    @PostMapping("/chat/completions")
    public ResponseEntity<StreamingResponseBody> openAiChatCompletions(
            @PathVariable("providerId") String providerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "x-api-key", required = false) String apiKeyHeader,
            @RequestHeader(value = "X-Request-Id", required = false) String requestIdHeader,
            @RequestBody String rawBody) {
        String rawGwKey = extractGatewayKey(authHeader, apiKeyHeader);
        return proxyService.forward(rawGwKey, providerId, "openai", "/chat/completions", rawBody, requestIdHeader, null);
    }

    /**
     * Anthropic Messages 推理接口：替换 gwm_* 别名与上游 x-api-key，逐帧透传 SSE 流或非流式 JSON。
     */
    @PostMapping("/messages")
    public ResponseEntity<StreamingResponseBody> anthropicMessages(
            @PathVariable("providerId") String providerId,
            @RequestHeader(value = "x-api-key", required = false) String apiKeyHeader,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "anthropic-version", required = false) String anthropicVersion,
            @RequestHeader(value = "X-Request-Id", required = false) String requestIdHeader,
            @RequestBody String rawBody) {
        String rawGwKey = extractGatewayKey(authHeader, apiKeyHeader);
        return proxyService.forward(rawGwKey, providerId, "anthropic", "/v1/messages", rawBody, requestIdHeader, anthropicVersion);
    }

    /**
     * OpenAI Responses API 推理接口：支持流式与非流式原样透传及 usage 计量。
     */
    @PostMapping("/responses")
    public ResponseEntity<StreamingResponseBody> openAiResponses(
            @PathVariable("providerId") String providerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "x-api-key", required = false) String apiKeyHeader,
            @RequestHeader(value = "X-Request-Id", required = false) String requestIdHeader,
            @RequestBody String rawBody) {
        String rawGwKey = extractGatewayKey(authHeader, apiKeyHeader);
        return proxyService.forward(rawGwKey, providerId, "openai_responses", "/responses", rawBody, requestIdHeader, null);
    }

    /**
     * Gemini 原生推理接口（支持 :generateContent 非流式与 :streamGenerateContent SSE 流式透传及 usageMetadata 计量）。
     */
    @PostMapping("/models/{modelAction}")
    public ResponseEntity<StreamingResponseBody> geminiNative(
            @PathVariable("providerId") String providerId,
            @PathVariable("modelAction") String modelAction,
            @RequestHeader(value = "x-goog-api-key", required = false) String googApiKey,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
            @RequestHeader(value = "x-api-key", required = false) String apiKeyHeader,
            @RequestHeader(value = "X-Request-Id", required = false) String requestIdHeader,
            @RequestBody String rawBody) {
        String rawGwKey = StringUtils.hasText(googApiKey) ? googApiKey.trim() : extractGatewayKey(authHeader, apiKeyHeader);
        return proxyService.forwardGemini(rawGwKey, providerId, modelAction, rawBody, requestIdHeader);
    }

    private String extractGatewayKey(String authHeader, String apiKeyHeader) {
        if (StringUtils.hasText(apiKeyHeader)) {
            return apiKeyHeader.trim();
        }
        if (StringUtils.hasText(authHeader) && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authHeader.substring(7).trim();
        }
        return null;
    }
}
