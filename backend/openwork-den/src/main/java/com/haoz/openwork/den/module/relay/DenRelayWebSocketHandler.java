package com.haoz.openwork.den.module.relay;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WebSocket 反向中继核心处理器。
 * 负责维护设备上线/下线生命周期、30 秒周期 ping/pong 保活、90 秒超时清理以及上行帧分发。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DenRelayWebSocketHandler extends TextWebSocketHandler {

    /**
     * 心跳下发周期（秒）
     */
    public static final int HEARTBEAT_INTERVAL_SECONDS = 30;

    /**
     * 无心跳响应超时断开阈值（秒）
     */
    public static final Duration HEARTBEAT_TIMEOUT = Duration.ofSeconds(90);

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenRelaySessionRegistry sessionRegistry;
    private final DenRemoteDeviceService deviceService;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<List<DenRelayFrameListener>> frameListenersProvider;
    private final ObjectProvider<DenRelayBrokerService> brokerServiceProvider;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String organizationId = attr(session, DenRelayHandshakeInterceptor.ATTR_ORGANIZATION_ID);
        String userId = attr(session, DenRelayHandshakeInterceptor.ATTR_USER_ID);
        String deviceId = attr(session, DenRelayHandshakeInterceptor.ATTR_DEVICE_ID);
        String effectiveMode = attr(session, DenRelayHandshakeInterceptor.ATTR_EFFECTIVE_MODE);
        if (deviceId == null) {
            return;
        }

        sessionRegistry.register(deviceId, organizationId, userId, effectiveMode, session);
        DenRelayBrokerService broker = brokerServiceProvider.getIfAvailable();
        if (broker != null) {
            broker.markClusterOnline(deviceId);
        }
        deviceService.touchLastSeen(deviceId);
        deviceService.appendEvent(
                organizationId,
                deviceId,
                "relay_connected",
                "已建立加密中继长连接（远程模式：" + effectiveMode + "）",
                userId);

        Map<String, Object> welcome = new LinkedHashMap<>();
        welcome.put("type", "welcome");
        welcome.put("deviceId", deviceId);
        welcome.put("effectiveMode", effectiveMode);
        welcome.put("heartbeatSeconds", HEARTBEAT_INTERVAL_SECONDS);
        welcome.put("ts", System.currentTimeMillis());
        sessionRegistry.sendJson(deviceId, welcome);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String deviceId = attr(session, DenRelayHandshakeInterceptor.ATTR_DEVICE_ID);
        if (deviceId == null) {
            return;
        }
        sessionRegistry.markHeartbeat(deviceId);

        Map<String, Object> frame;
        try {
            frame = objectMapper.readValue(message.getPayload(), MAP_TYPE);
        } catch (Exception ex) {
            log.debug("Ignored invalid JSON relay frame from device {}: {}", deviceId, ex.getMessage());
            return;
        }

        String type = frame.get("type") == null ? "" : String.valueOf(frame.get("type"));
        if ("ping".equals(type)) {
            DenRelayBrokerService broker = brokerServiceProvider.getIfAvailable();
            if (broker != null) {
                broker.markClusterOnline(deviceId);
            }
            deviceService.touchLastSeen(deviceId);
            Map<String, Object> pong = new LinkedHashMap<>();
            pong.put("type", "pong");
            pong.put("ts", frame.getOrDefault("ts", System.currentTimeMillis()));
            sessionRegistry.sendJson(deviceId, pong);
            return;
        }
        if ("pong".equals(type)) {
            DenRelayBrokerService broker = brokerServiceProvider.getIfAvailable();
            if (broker != null) {
                broker.markClusterOnline(deviceId);
            }
            deviceService.touchLastSeen(deviceId);
            return;
        }

        List<DenRelayFrameListener> listeners = frameListenersProvider.getIfAvailable();
        if (listeners != null) {
            for (DenRelayFrameListener listener : listeners) {
                try {
                    listener.onDeviceFrame(deviceId, frame);
                } catch (Exception ex) {
                    log.warn("Relay frame listener error for device {}: {}", deviceId, ex.getMessage());
                }
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String organizationId = attr(session, DenRelayHandshakeInterceptor.ATTR_ORGANIZATION_ID);
        String userId = attr(session, DenRelayHandshakeInterceptor.ATTR_USER_ID);
        String deviceId = attr(session, DenRelayHandshakeInterceptor.ATTR_DEVICE_ID);
        if (deviceId == null) {
            return;
        }
        boolean removed = sessionRegistry.unregister(deviceId, session.getId());
        if (removed) {
            DenRelayBrokerService broker = brokerServiceProvider.getIfAvailable();
            if (broker != null) {
                broker.clearClusterOnline(deviceId);
            }
        }
        if (removed && organizationId != null) {
            String reason = status != null && status.getReason() != null ? status.getReason() : "closed";
            deviceService.appendEvent(
                    organizationId,
                    deviceId,
                    "state_changed",
                    "中继长连接已断开（" + reason + "）",
                    userId);
        }
    }

    /**
     * 每 30 秒向所有在线会话发送 ping，并驱逐超过 90 秒无响应的僵死连接。
     */
    @Scheduled(fixedDelay = 30_000L, initialDelay = 30_000L)
    public void heartbeatSweep() {
        List<String> evicted = sessionRegistry.sendHeartbeatsAndEvict(HEARTBEAT_TIMEOUT);
        if (!evicted.isEmpty()) {
            log.info("Evicted {} timed-out relay WebSocket sessions: {}", evicted.size(), evicted);
        }
    }

    private String attr(WebSocketSession session, String key) {
        Object val = session.getAttributes().get(key);
        return val == null ? null : String.valueOf(val);
    }
}
