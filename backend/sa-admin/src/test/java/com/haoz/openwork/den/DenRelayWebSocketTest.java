package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.relay.DenRelaySessionRegistry;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T4.1 WebSocket 反向中继握手鉴权与心跳保活真实容器集成测试。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DenRelayWebSocketTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenOrganizationDao organizations;

    @Autowired
    private DenRemoteDeviceService deviceService;

    @Autowired
    private DenRelaySessionRegistry sessionRegistry;

    @Autowired
    private ObjectMapper objectMapper;

    /** 试点组织和旧组织都可按设备策略上报、建连和保活。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEnforceHandshakeAuthAndRespondToPingHeartbeat(boolean knowledgePilot) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "ws-owner-" + suffix + "@haoz.test";
        DenOrganizationEntity org = orgService.createOrganization(
                "ws-org-" + suffix, "WS Org " + suffix, 10, ownerEmail, "WS Owner", "Pass123456!", 1L);
        if (knowledgePilot) {
            org.setFeatureFlagsJson("{\"managedWork\":{\"knowledgeChat\":true}}");
            organizations.updateById(org);
        }

        // 1. 登录获取 Den Token
        ResponseEntity<String> loginResp = restTemplate.postForEntity(
                "/api/auth/sign-in/email",
                Map.of("email", ownerEmail, "password", "Pass123456!"),
                String.class);
        assertEquals(200, loginResp.getStatusCode().value());
        String token = objectMapper.readTree(loginResp.getBody()).path("token").asText();
        assertNotNull(token);

        // 2. 上报本机设备
        HttpHeaders authHeaders = new HttpHeaders();
        authHeaders.setBearerAuth(token);
        authHeaders.set("x-openwork-org-id", org.getId());
        authHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> reportResp = restTemplate.exchange(
                "/v1/remote-devices/this-computer",
                HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "installId", "ws-install-" + suffix + "-0001",
                        "label", "WS Test Mac",
                        "platform", "darwin",
                        "appVersion", "0.14.0"), authHeaders),
                String.class);
        assertEquals(200, reportResp.getStatusCode().value());
        String deviceId = objectMapper.readTree(reportResp.getBody()).path("device").path("id").asText();
        assertNotNull(deviceId);

        StandardWebSocketClient wsClient = new StandardWebSocketClient();
        String baseWsUrl = "ws://localhost:" + port + "/v1/relay/ws";

        // 3. 非法 Token 握手必须被拒绝
        assertThrows(ExecutionException.class, () -> wsClient.execute(
                new TextWebSocketHandler() {},
                new WebSocketHttpHeaders(),
                URI.create(baseWsUrl + "?deviceId=" + deviceId + "&token=invalid-token")).get(5, TimeUnit.SECONDS));

        // 4. 组织默认策略为 off，合法 Token 握手也必须被拒绝
        WebSocketHttpHeaders validWsHeaders = new WebSocketHttpHeaders();
        validWsHeaders.add(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        validWsHeaders.add("x-openwork-org-id", org.getId());
        assertThrows(ExecutionException.class, () -> wsClient.execute(
                new TextWebSocketHandler() {},
                validWsHeaders,
                URI.create(baseWsUrl + "?deviceId=" + deviceId)).get(5, TimeUnit.SECONDS));

        // 5. 管理员放开组织策略为 all，且员工开启本机远程访问为 all
        deviceService.updateOrgMaxRemoteAccessMode(org.getId(), "all", "1");
        ResponseEntity<String> accessResp = restTemplate.exchange(
                "/v1/computers/" + deviceId + "/access",
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("mode", "all"), authHeaders),
                String.class);
        assertEquals(200, accessResp.getStatusCode().value());

        // 6. 合法设备建连，收到 welcome 帧并验证 ping/pong 保活
        BlockingQueue<String> inbox = new LinkedBlockingQueue<>();
        WebSocketSession wsSession = wsClient.execute(
                new TextWebSocketHandler() {
                    @Override
                    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                        inbox.offer(message.getPayload());
                    }
                },
                validWsHeaders,
                URI.create(baseWsUrl + "?deviceId=" + deviceId)).get(5, TimeUnit.SECONDS);

        try {
            String welcomeRaw = inbox.poll(5, TimeUnit.SECONDS);
            assertNotNull(welcomeRaw, "建连后应收到 welcome 帧");
            JsonNode welcome = objectMapper.readTree(welcomeRaw);
            assertEquals("welcome", welcome.path("type").asText());
            assertEquals(deviceId, welcome.path("deviceId").asText());
            assertTrue(sessionRegistry.isOnlineLocally(deviceId));

            // 发送 ping，应立即收到 pong
            wsSession.sendMessage(new TextMessage("{\"type\":\"ping\",\"ts\":123456789}"));
            String pongRaw = inbox.poll(5, TimeUnit.SECONDS);
            assertNotNull(pongRaw, "发送 ping 后应收到 pong 帧");
            JsonNode pong = objectMapper.readTree(pongRaw);
            assertEquals("pong", pong.path("type").asText());
            assertEquals(123456789L, pong.path("ts").asLong());
        } finally {
            wsSession.close();
        }

        // 等待服务端 onClose 清理注册表
        long deadline = System.currentTimeMillis() + 3000;
        while (sessionRegistry.isOnlineLocally(deviceId) && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertFalse(sessionRegistry.isOnlineLocally(deviceId));
    }
}
