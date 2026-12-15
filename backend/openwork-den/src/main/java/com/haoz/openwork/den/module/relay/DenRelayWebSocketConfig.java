package com.haoz.openwork.den.module.relay;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Spring WebSocket 反向中继端点注册配置。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class DenRelayWebSocketConfig implements WebSocketConfigurer {

    public static final String RELAY_WS_PATH = "/v1/relay/ws";

    private final DenRelayWebSocketHandler relayWebSocketHandler;
    private final DenRelayHandshakeInterceptor handshakeInterceptor;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(relayWebSocketHandler, RELAY_WS_PATH)
                .addInterceptors(handshakeInterceptor)
                .setAllowedOriginPatterns("*");
    }
}
