package com.haoz.openwork.den.module.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本节点 WebSocket 反向中继会话注册表。
 * 负责维护 deviceId 与在线 WebSocketSession 的映射、线程安全发帧、心跳超时清理以及本地强制踢线。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DenRelaySessionRegistry {

    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, RelaySessionHolder> sessions = new ConcurrentHashMap<>();

    /**
     * 注册设备 WebSocket 会话；若同一 deviceId 已存在旧连接则先优雅关闭旧连接。
     */
    public void register(String deviceId, String organizationId, String userId, String effectiveMode, WebSocketSession session) {
        RelaySessionHolder holder = new RelaySessionHolder(deviceId, organizationId, userId, effectiveMode, session);
        RelaySessionHolder previous = sessions.put(deviceId, holder);
        if (previous != null && previous.getSession() != session) {
            closeQuietly(previous.getSession(), CloseStatus.NORMAL.withReason("replaced_by_new_connection"));
        }
    }

    /**
     * 注销设备会话（仅当注册表中仍是当前 sessionId 时移除，避免覆盖刚完成的新重连）。
     */
    public boolean unregister(String deviceId, String sessionId) {
        RelaySessionHolder existing = sessions.get(deviceId);
        if (existing != null && existing.getSession().getId().equals(sessionId)) {
            return sessions.remove(deviceId, existing);
        }
        return false;
    }

    /**
     * 查询设备是否在线于当前后端节点。
     */
    public boolean isOnlineLocally(String deviceId) {
        RelaySessionHolder holder = sessions.get(deviceId);
        return holder != null && holder.getSession().isOpen();
    }

    /**
     * 获取本地会话持有对象。
     */
    public Optional<RelaySessionHolder> get(String deviceId) {
        RelaySessionHolder holder = sessions.get(deviceId);
        if (holder != null && holder.getSession().isOpen()) {
            return Optional.of(holder);
        }
        return Optional.empty();
    }

    /**
     * 获取当前节点所有在线设备 ID 快照。
     */
    public Set<String> getOnlineDeviceIds() {
        return Set.copyOf(sessions.keySet());
    }

    /**
     * 刷新设备的最近心跳响应时间。
     */
    public void markHeartbeat(String deviceId) {
        RelaySessionHolder holder = sessions.get(deviceId);
        if (holder != null) {
            holder.touch();
        }
    }

    /**
     * 向指定设备发送 JSON 帧（按会话粒度加锁，避免并发 sendMessage 触发容器异常）。
     */
    public boolean sendJson(String deviceId, Map<String, Object> frame) {
        RelaySessionHolder holder = sessions.get(deviceId);
        if (holder == null || !holder.getSession().isOpen()) {
            return false;
        }
        try {
            String payload = objectMapper.writeValueAsString(frame);
            synchronized (holder.getSendLock()) {
                if (!holder.getSession().isOpen()) {
                    return false;
                }
                holder.getSession().sendMessage(new TextMessage(payload));
            }
            return true;
        } catch (Exception ex) {
            log.warn("Failed to send relay frame to device {}: {}", deviceId, ex.getMessage());
            return false;
        }
    }

    /**
     * 本地强制断开指定设备：先发送 force_disconnect 通知帧，再立即关闭连接并移除注册表。
     */
    public boolean forceDisconnectLocal(String deviceId, String reason) {
        RelaySessionHolder holder = sessions.remove(deviceId);
        if (holder == null) {
            return false;
        }
        try {
            Map<String, Object> notice = new LinkedHashMap<>();
            notice.put("type", "force_disconnect");
            notice.put("reason", reason != null ? reason : "admin_revoked");
            notice.put("ts", System.currentTimeMillis());
            String payload = objectMapper.writeValueAsString(notice);
            synchronized (holder.getSendLock()) {
                if (holder.getSession().isOpen()) {
                    holder.getSession().sendMessage(new TextMessage(payload));
                }
            }
        } catch (Exception ex) {
            log.debug("Ignored error sending force_disconnect to device {}: {}", deviceId, ex.getMessage());
        }
        closeQuietly(holder.getSession(), CloseStatus.POLICY_VIOLATION.withReason("force_disconnect"));
        return true;
    }

    /**
     * 向所有本地会话下发服务端 ping，并清理超过 timeout 未响应的僵死会话。
     */
    public List<String> sendHeartbeatsAndEvict(Duration timeout) {
        Instant now = Instant.now();
        List<String> evicted = new ArrayList<>();
        for (Map.Entry<String, RelaySessionHolder> entry : sessions.entrySet()) {
            String deviceId = entry.getKey();
            RelaySessionHolder holder = entry.getValue();
            if (!holder.getSession().isOpen()) {
                sessions.remove(deviceId, holder);
                evicted.add(deviceId);
                continue;
            }
            if (Duration.between(holder.getLastActiveAt(), now).compareTo(timeout) > 0) {
                sessions.remove(deviceId, holder);
                closeQuietly(holder.getSession(), CloseStatus.SESSION_NOT_RELIABLE.withReason("heartbeat_timeout"));
                evicted.add(deviceId);
                continue;
            }
            Map<String, Object> ping = new LinkedHashMap<>();
            ping.put("type", "ping");
            ping.put("ts", System.currentTimeMillis());
            sendJson(deviceId, ping);
        }
        return evicted;
    }

    private void closeQuietly(WebSocketSession session, CloseStatus status) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            session.close(status);
        } catch (IOException ignored) {
            // 忽略关闭异常
        }
    }

    /**
     * 单个在线设备会话持有对象
     */
    @Getter
    public static class RelaySessionHolder {
        private final String deviceId;
        private final String organizationId;
        private final String userId;
        private final String effectiveMode;
        private final WebSocketSession session;
        private final Instant connectedAt;
        private volatile Instant lastActiveAt;
        private final Object sendLock = new Object();

        public RelaySessionHolder(String deviceId, String organizationId, String userId, String effectiveMode, WebSocketSession session) {
            this.deviceId = deviceId;
            this.organizationId = organizationId;
            this.userId = userId;
            this.effectiveMode = effectiveMode;
            this.session = session;
            this.connectedAt = Instant.now();
            this.lastActiveAt = this.connectedAt;
        }

        public void touch() {
            this.lastActiveAt = Instant.now();
        }
    }
}
