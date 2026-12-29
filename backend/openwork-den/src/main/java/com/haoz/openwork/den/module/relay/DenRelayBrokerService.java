package com.haoz.openwork.den.module.relay;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.device.domain.entity.DenRemoteDeviceEntity;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 基于 Redis Pub/Sub 的跨节点中继路由与流式调度服务。
 * 职责：
 * 1. 下发 http_request / probe / force_disconnect 到 Redis 下行通道，由持有目标设备连接的节点投递；
 * 2. 接收桌面端回传的 http_chunk / http_end / http_error / probe_ack 并经 Redis 上行通道唤醒调用方；
 * 3. 注册到 DenRemoteDeviceService 的强退钩子，实现管理员强退时秒级全集群广播踢断在线 WebSocket。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DenRelayBrokerService implements DenRelayFrameListener, MessageListener {

    public static final String CHANNEL_DOWNLINK = "openwork:relay:downlink";
    public static final String CHANNEL_UPLINK = "openwork:relay:uplink";
    private static final String ONLINE_KEY_PREFIX = "openwork:relay:online:";
    private static final Duration ONLINE_TTL = Duration.ofSeconds(120);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenRelaySessionRegistry sessionRegistry;
    private final DenOrganizationFacade organizations;
    private final DenRemoteDeviceService deviceService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final DenRelayStreamWriter streamWriter;

    /**
     * 本节点正在等待流式回传的 SSE 请求映射：requestId -> SseEmitter
     */
    private final ConcurrentHashMap<String, SseEmitter> pendingStreams = new ConcurrentHashMap<>();

    /**
     * 本节点正在等待 Ping 探测响应的 Future 映射：requestId -> Future
     */
    private final ConcurrentHashMap<String, CompletableFuture<Map<String, Object>>> pendingProbes = new ConcurrentHashMap<>();

    /** 注册管理员断开设备时的广播回调。 */
    @PostConstruct
    public void init() {
        deviceService.registerDisconnectListener(deviceId -> publishForceDisconnect(deviceId, "admin_revoked"));
    }

    /**
     * 标记设备中继通道在集群内在线（写入带 TTL 的 Redis 键，便于跨节点判断）。
     */
    public void markClusterOnline(String deviceId) {
        try {
            stringRedisTemplate.opsForValue().set(ONLINE_KEY_PREFIX + deviceId, "1", ONLINE_TTL);
        } catch (Exception ex) {
            log.debug("Failed to set relay online key for {}: {}", deviceId, ex.getMessage());
        }
    }

    /**
     * 清除设备的集群在线标记。
     */
    public void clearClusterOnline(String deviceId) {
        try {
            stringRedisTemplate.delete(ONLINE_KEY_PREFIX + deviceId);
        } catch (Exception ex) {
            log.debug("Failed to clear relay online key for {}: {}", deviceId, ex.getMessage());
        }
    }

    /**
     * 判断设备当前是否建立着可用的 WebSocket 中继连接（先查本节点，再查 Redis 集群标记）。
     */
    public boolean isRelayOnline(String deviceId) {
        if (sessionRegistry.isOnlineLocally(deviceId)) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.hasKey(ONLINE_KEY_PREFIX + deviceId));
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * 广播强制断开指令，通知持有该设备长连接的任意后端节点立即下发 force_disconnect 并关闭 WebSocket。
     */
    public void publishForceDisconnect(String deviceId, String reason) {
        clearClusterOnline(deviceId);
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("action", "force_disconnect");
        msg.put("deviceId", deviceId);
        msg.put("reason", reason != null ? reason : "admin_revoked");
        msg.put("ts", System.currentTimeMillis());
        publish(CHANNEL_DOWNLINK, msg);
    }

    /**
     * 云端下发远程 HTTP 指令，并通过 SSE 流式回传桌面端响应分片。
     */
    public SseEmitter dispatchStream(
            String organizationId,
            String userId,
            String deviceId,
            String method,
            String path,
            Map<String, Object> headers,
            String body,
            long timeoutMs) {
        requireDispatchAllowed(organizationId, userId, deviceId);
        if (!isRelayOnline(deviceId)) {
            throw new DenApiException(503, "relay_offline", "目标设备当前未建立中继长连接");
        }

        String requestId = UlidGenerator.nextId("rreq_");
        SseEmitter emitter = new SseEmitter(timeoutMs > 0 ? timeoutMs : 60_000L);
        pendingStreams.put(requestId, emitter);
        emitter.onCompletion(() -> pendingStreams.remove(requestId));
        emitter.onTimeout(() -> {
            pendingStreams.remove(requestId);
            emitter.complete();
        });
        emitter.onError(err -> pendingStreams.remove(requestId));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", "http_request");
        payload.put("deviceId", deviceId);
        payload.put("requestId", requestId);
        payload.put("method", method != null && !method.isBlank() ? method.toUpperCase() : "GET");
        payload.put("path", path != null && !path.isBlank() ? path : "/");
        payload.put("headers", headers != null ? headers : Map.of());
        payload.put("body", body);
        payload.put("ts", System.currentTimeMillis());

        publish(CHANNEL_DOWNLINK, payload);
        return emitter;
    }

    /**
     * 管理员连通性探测（Ping）：经由 Redis + WebSocket 中继向在线桌面端发送探测帧并返回真实往返耗时（ms）。
     */
    public Map<String, Object> probeDevice(String organizationId, String deviceId, long timeoutMs) {
        DenRemoteDeviceEntity device = deviceService.requireDeviceInOrg(organizationId, deviceId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deviceId", deviceId);
        result.put("label", device.getLabel());

        if (device.getDisconnectedAt() != null) {
            result.put("reachable", false);
            result.put("relayConnected", false);
            result.put("message", "该设备已被断开，无法探测");
            return result;
        }
        if (!isRelayOnline(deviceId)) {
            result.put("reachable", false);
            result.put("relayConnected", false);
            result.put("message", "设备尚未建立 WebSocket 中继长连接（请确认组织与本机均已开启远程访问）");
            return result;
        }

        String requestId = UlidGenerator.nextId("rprb_");
        CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();
        pendingProbes.put(requestId, future);
        long startMs = System.currentTimeMillis();

        Map<String, Object> probeMsg = new LinkedHashMap<>();
        probeMsg.put("action", "probe");
        probeMsg.put("deviceId", deviceId);
        probeMsg.put("requestId", requestId);
        probeMsg.put("ts", startMs);
        publish(CHANNEL_DOWNLINK, probeMsg);

        try {
            Map<String, Object> ack = future.get(timeoutMs > 0 ? timeoutMs : 5000L, TimeUnit.MILLISECONDS);
            long rttMs = Math.max(1L, System.currentTimeMillis() - startMs);
            boolean localServerOk = Boolean.TRUE.equals(ack.get("localServerOk"));
            result.put("reachable", true);
            result.put("relayConnected", true);
            result.put("rttMs", rttMs);
            result.put("localServerOk", localServerOk);
            result.put("detail", ack.get("detail"));
            result.put("message", localServerOk
                    ? "中继通道连通正常，本机服务响应正常（" + rttMs + " ms）"
                    : "中继通道连通正常（" + rttMs + " ms），但本机服务未就绪");
            return result;
        } catch (TimeoutException ex) {
            result.put("reachable", false);
            result.put("relayConnected", isRelayOnline(deviceId));
            result.put("message", "探测超时（" + timeoutMs + " ms 内未收到桌面端响应）");
            return result;
        } catch (Exception ex) {
            result.put("reachable", false);
            result.put("relayConnected", isRelayOnline(deviceId));
            result.put("message", "探测异常：" + ex.getMessage());
            return result;
        } finally {
            pendingProbes.remove(requestId);
        }
    }

    /**
     * 桌面端经由 WebSocket 上行回传业务帧时，发布到 Redis 上行通道供发起节点消费。
     */
    @Override
    public void onDeviceFrame(String deviceId, Map<String, Object> frame) {
        String type = frame.get("type") == null ? "" : String.valueOf(frame.get("type"));
        if ("http_chunk".equals(type) || "http_end".equals(type) || "http_error".equals(type) || "probe_ack".equals(type)) {
            Map<String, Object> uplink = new LinkedHashMap<>(frame);
            uplink.put("deviceId", deviceId);
            publish(CHANNEL_UPLINK, uplink);
        }
    }

    /**
     * Redis Pub/Sub 订阅回调：区分下行通道（投递到本地设备 WebSocket）与上行通道（唤醒本地 SSE / Ping Future）。
     */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        Map<String, Object> payload;
        try {
            payload = objectMapper.readValue(body, MAP_TYPE);
        } catch (Exception ex) {
            log.debug("Ignored malformed Redis relay message on {}: {}", channel, ex.getMessage());
            return;
        }

        if (CHANNEL_DOWNLINK.equals(channel)) {
            handleDownlink(payload);
        } else if (CHANNEL_UPLINK.equals(channel)) {
            handleUplink(payload);
        }
    }

    /** 设备连接可用于诊断，只有保留原有远程功能的组织能下发业务请求。 */
    private void requireDispatchAllowed(String organizationId, String userId, String deviceId) {
        if (organizations.managedWork(organizationId) != DenOrganizationFacade.ManagedWork.LEGACY) {
            throw new DenApiException(403, "feature_disabled", "当前组织未开放此功能");
        }
        deviceService.verifyDeviceForRelay(organizationId, userId, deviceId);
    }

    /** 将消息投递给本节点设备，强退及探测不依赖业务请求权限。 */
    private void handleDownlink(Map<String, Object> payload) {
        String deviceId = asString(payload.get("deviceId"));
        String action = asString(payload.get("action"));
        if (deviceId == null || action == null || !sessionRegistry.isOnlineLocally(deviceId)) {
            return;
        }
        if ("force_disconnect".equals(action)) {
            sessionRegistry.forceDisconnectLocal(deviceId, asString(payload.get("reason")));
            return;
        }
        if ("http_request".equals(action)) {
            // 入队后策略可能已变化，使用当前连接的真实身份再验一次。
            var session = sessionRegistry.get(deviceId).orElse(null);
            if (session == null || payload.get("requestId") == null) {
                return;
            }
            try {
                requireDispatchAllowed(session.getOrganizationId(), session.getUserId(), deviceId);
            } catch (DenApiException denied) {
                publish(CHANNEL_UPLINK, Map.of("type", "http_error", "deviceId", deviceId,
                        "requestId", payload.get("requestId"), "status", 403, "error", "当前无权执行远程请求"));
                return;
            }
            Map<String, Object> wsFrame = new LinkedHashMap<>();
            wsFrame.put("type", "http_request");
            wsFrame.put("requestId", payload.get("requestId"));
            wsFrame.put("method", payload.get("method"));
            wsFrame.put("path", payload.get("path"));
            wsFrame.put("headers", payload.get("headers"));
            wsFrame.put("body", payload.get("body"));
            wsFrame.put("ts", payload.get("ts"));
            sessionRegistry.sendJson(deviceId, wsFrame);
            return;
        }
        if ("probe".equals(action)) {
            Map<String, Object> wsFrame = new LinkedHashMap<>();
            wsFrame.put("type", "probe");
            wsFrame.put("requestId", payload.get("requestId"));
            wsFrame.put("ts", payload.get("ts"));
            sessionRegistry.sendJson(deviceId, wsFrame);
        }
    }

    /** 探测立即唤醒等待方，流式消息按请求分配到有界队列。 */
    private void handleUplink(Map<String, Object> payload) {
        String type = asString(payload.get("type"));
        String requestId = asString(payload.get("requestId"));
        if (type == null || requestId == null) {
            return;
        }
        if ("probe_ack".equals(type)) {
            CompletableFuture<Map<String, Object>> future = pendingProbes.remove(requestId);
            if (future != null) {
                future.complete(payload);
            }
            return;
        }

        if (!pendingStreams.containsKey(requestId)) {
            return;
        }
        try {
            streamWriter.execute(requestId, () -> writeStreamFrame(requestId, type, payload));
        } catch (RejectedExecutionException busy) {
            // 饱和时终止该请求，不能跳过中间分片后再返回正常结束。
            SseEmitter emitter = pendingStreams.remove(requestId);
            if (emitter != null) {
                emitter.completeWithError(new IllegalStateException("中继响应队列已满"));
            }
        }
    }

    /** 出队时再次检查请求是否已结束或超时，丢弃迟到帧。 */
    private void writeStreamFrame(String requestId, String type, Map<String, Object> payload) {
        SseEmitter emitter = pendingStreams.get(requestId);
        if (emitter == null) {
            return;
        }
        try {
            if ("http_chunk".equals(type)) {
                emitter.send(SseEmitter.event()
                        .name("chunk")
                        .data(payload, MediaType.APPLICATION_JSON));
            } else if ("http_end".equals(type)) {
                emitter.send(SseEmitter.event()
                        .name("end")
                        .data(payload, MediaType.APPLICATION_JSON));
                pendingStreams.remove(requestId);
                emitter.complete();
            } else if ("http_error".equals(type)) {
                emitter.send(SseEmitter.event()
                        .name("error")
                        .data(payload, MediaType.APPLICATION_JSON));
                pendingStreams.remove(requestId);
                emitter.complete();
            }
        } catch (Exception ex) {
            pendingStreams.remove(requestId);
            emitter.completeWithError(ex);
        }
    }

    private void publish(String channel, Map<String, Object> payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            stringRedisTemplate.convertAndSend(channel, json);
        } catch (Exception ex) {
            log.warn("Failed to publish relay message to {}: {}", channel, ex.getMessage());
        }
    }

    private String asString(Object val) {
        return val == null ? null : String.valueOf(val);
    }
}
