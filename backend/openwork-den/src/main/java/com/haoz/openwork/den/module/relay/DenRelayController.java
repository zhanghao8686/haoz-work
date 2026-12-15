package com.haoz.openwork.den.module.relay;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * 云端远程中继指令下发控制器（Bearer Den Token 鉴权）。
 * 接收云端/移动端的远程指令，经 Redis Pub/Sub 路由到目标在线桌面端并以 SSE 流式回传响应分片。
 *
 * @author haoz
 * @date 2026-12-15
 */
@RestController
@RequestMapping("/v1/relay")
@RequiredArgsConstructor
public class DenRelayController {

    private final DenRelayBrokerService brokerService;

    /**
     * 向指定在线设备下发 HTTP 请求并建立 SSE 流式响应通道。
     */
    @PostMapping(value = "/devices/{deviceId}/dispatch", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter dispatch(
            @PathVariable String deviceId,
            @RequestBody(required = false) Map<String, Object> request) {
        DenRequestContext ctx = DenRequestContextHolder.get();
        if (ctx == null) {
            throw DenApiException.unauthorized("未登录或会话已失效");
        }
        Map<String, Object> body = request != null ? request : Map.of();
        String method = body.get("method") == null ? "GET" : String.valueOf(body.get("method"));
        String path = body.get("path") == null ? "/" : String.valueOf(body.get("path"));
        @SuppressWarnings("unchecked")
        Map<String, Object> headers = body.get("headers") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();
        String reqBody = body.get("body") == null ? null : String.valueOf(body.get("body"));
        long timeoutMs = body.get("timeoutMs") instanceof Number n ? n.longValue() : 60_000L;

        return brokerService.dispatchStream(
                ctx.getOrganizationId(),
                ctx.getUserId(),
                deviceId,
                method,
                path,
                headers,
                reqBody,
                timeoutMs);
    }
}
