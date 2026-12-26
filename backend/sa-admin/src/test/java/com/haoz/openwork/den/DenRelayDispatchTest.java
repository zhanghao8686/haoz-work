package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.device.service.DenRemoteDeviceService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.relay.DenRelayBrokerService;
import com.haoz.openwork.den.module.relay.DenRelaySessionRegistry;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T4.2 端到端中继指令转发、Ping 探测与管理员强退 Redis 广播集成测试。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DenRelayDispatchTest {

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
    private DenRelayBrokerService brokerService;

    @Autowired
    private DenRelaySessionRegistry sessionRegistry;

    @Autowired
    private ObjectMapper objectMapper;

    /** 非试点允许中继，切入知识试点后只保留诊断和强退。 */
    @Test
    void shouldRouteProbeAndSseDispatchAndBroadcastForceDisconnectOverRedis() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "relay-owner-" + suffix + "@haoz.test";
        DenOrganizationEntity org = orgService.createOrganization(
                "relay-org-" + suffix, "Relay Org " + suffix, 10, ownerEmail, "Relay Owner", "Pass123456!", 1L);

        // 1. 登录并注册本机设备
        ResponseEntity<String> loginResp = restTemplate.postForEntity(
                "/api/auth/sign-in/email",
                Map.of("email", ownerEmail, "password", "Pass123456!"),
                String.class);
        assertEquals(200, loginResp.getStatusCode().value());
        String token = objectMapper.readTree(loginResp.getBody()).path("token").asText();

        HttpHeaders authHeaders = new HttpHeaders();
        authHeaders.setBearerAuth(token);
        authHeaders.set("x-openwork-org-id", org.getId());
        authHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> reportResp = restTemplate.exchange(
                "/v1/remote-devices/this-computer",
                HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "installId", "relay-install-" + suffix + "-0001",
                        "label", "Relay Test Mac",
                        "platform", "darwin",
                        "appVersion", "0.14.0"), authHeaders),
                String.class);
        assertEquals(200, reportResp.getStatusCode().value());
        String deviceId = objectMapper.readTree(reportResp.getBody()).path("device").path("id").asText();

        // 开启组织上限与本机权限
        deviceService.updateOrgMaxRemoteAccessMode(org.getId(), "all", "admin:1");
        ResponseEntity<String> accessResp = restTemplate.exchange(
                "/v1/computers/" + deviceId + "/access",
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("mode", "all"), authHeaders),
                String.class);
        assertEquals(200, accessResp.getStatusCode().value());

        // 2. 启动模拟桌面端 WebSocket 客户端，自动响应 probe 与 http_request，并记录 force_disconnect
        BlockingQueue<JsonNode> forceDisconnectQueue = new LinkedBlockingQueue<>();
        AtomicInteger receivedRequests = new AtomicInteger();
        CountDownLatch welcomeLatch = new CountDownLatch(1);
        CountDownLatch closedLatch = new CountDownLatch(1);

        WebSocketHttpHeaders wsHeaders = new WebSocketHttpHeaders();
        wsHeaders.add(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        wsHeaders.add("x-openwork-org-id", org.getId());

        StandardWebSocketClient wsClient = new StandardWebSocketClient();
        WebSocketSession wsSession = wsClient.execute(
                new TextWebSocketHandler() {
                    @Override
                    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
                        JsonNode frame = objectMapper.readTree(message.getPayload());
                        String type = frame.path("type").asText();
                        if ("welcome".equals(type)) {
                            welcomeLatch.countDown();
                        } else if ("probe".equals(type)) {
                            Map<String, Object> ack = new LinkedHashMap<>();
                            ack.put("type", "probe_ack");
                            ack.put("requestId", frame.path("requestId").asText());
                            ack.put("localServerOk", true);
                            ack.put("detail", "openwork-server 127.0.0.1:4096 OK");
                            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(ack)));
                        } else if ("http_request".equals(type)) {
                            receivedRequests.incrementAndGet();
                            String reqId = frame.path("requestId").asText();
                            Map<String, Object> chunk1 = Map.of(
                                    "type", "http_chunk",
                                    "requestId", reqId,
                                    "status", 200,
                                    "chunk", "hello-part-1");
                            Map<String, Object> chunk2 = Map.of(
                                    "type", "http_chunk",
                                    "requestId", reqId,
                                    "status", 200,
                                    "chunk", "hello-part-2");
                            Map<String, Object> end = Map.of(
                                    "type", "http_end",
                                    "requestId", reqId,
                                    "status", 200);
                            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(chunk1)));
                            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(chunk2)));
                            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(end)));
                        } else if ("force_disconnect".equals(type)) {
                            forceDisconnectQueue.offer(frame);
                        }
                    }

                    @Override
                    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                        closedLatch.countDown();
                    }
                },
                wsHeaders,
                URI.create("ws://localhost:" + port + "/v1/relay/ws?deviceId=" + deviceId)).get(5, TimeUnit.SECONDS);

        assertTrue(welcomeLatch.await(5, TimeUnit.SECONDS), "应收到 welcome 帧");
        assertTrue(brokerService.isRelayOnline(deviceId));

        // 3. 验证管理员 Ping 连通性探测（经 Redis Pub/Sub -> WebSocket -> probe_ack）
        Map<String, Object> probeRes = brokerService.probeDevice(org.getId(), deviceId, 5000L);
        assertEquals(true, probeRes.get("reachable"));
        assertEquals(true, probeRes.get("localServerOk"));
        assertNotNull(probeRes.get("rttMs"));

        // 4. 验证云端 POST /v1/relay/devices/{deviceId}/dispatch 流式回传两个 chunk 与 end
        ResponseEntity<String> sseResp = restTemplate.exchange(
                "/v1/relay/devices/" + deviceId + "/dispatch",
                HttpMethod.POST,
                new HttpEntity<>(Map.of(
                        "method", "POST",
                        "path", "/session/test",
                        "body", "{\"prompt\":\"hi\"}"), authHeaders),
                String.class);
        assertEquals(200, sseResp.getStatusCode().value());
        String sseBody = sseResp.getBody();
        assertNotNull(sseBody);
        assertTrue(sseBody.contains("hello-part-1"), "SSE 流应包含第 1 个分片");
        assertTrue(sseBody.contains("hello-part-2"), "SSE 流应包含第 2 个分片");
        assertTrue(sseBody.contains("event:end"), "SSE 流应包含结束事件");

        // 5. 模拟切换前发出、切换后才到达连接节点的请求。用同一连接后续探测的回执确认已处理前序帧。
        var currentOrg = organizations.selectById(org.getId());
        currentOrg.setFeatureFlagsJson("{\"managedWork\":{\"knowledgeChat\":true,\"remote\":true}}");
        organizations.updateById(currentOrg);
        var userId = sessionRegistry.get(deviceId).orElseThrow().getUserId();
        brokerService.onMessage(new DefaultMessage(DenRelayBrokerService.CHANNEL_DOWNLINK.getBytes(StandardCharsets.UTF_8),
                objectMapper.writeValueAsBytes(Map.of("action", "http_request", "deviceId", deviceId,
                        "requestId", "pending-before-switch", "method", "GET", "path", "/session/test"))), null);
        assertEquals(true, brokerService.probeDevice(org.getId(), deviceId, 5000L).get("reachable"));
        assertAll(
                () -> assertEquals(1, receivedRequests.get(), "试点不再投递旧连接的远程指令"),
                () -> assertEquals("feature_disabled", assertThrows(DenApiException.class,
                        () -> brokerService.dispatchStream(org.getId(), userId, deviceId,
                                "GET", "/session/test", Map.of(), null, 5000L)).getCode()));

        // 6. 验证管理员强制断开后，经 Redis 秒级广播踢断在线 WebSocket
        deviceService.adminDisconnectDevice(org.getId(), deviceId, "admin:1", "安全演练强退");

        JsonNode notice = forceDisconnectQueue.poll(5, TimeUnit.SECONDS);
        assertNotNull(notice, "桌面端应立即收到 force_disconnect 通知帧");
        assertEquals("force_disconnect", notice.path("type").asText());
        assertEquals("admin_revoked", notice.path("reason").asText());
        assertTrue(closedLatch.await(5, TimeUnit.SECONDS), "服务端应在强退后立即关闭 WebSocket 连接");
        assertFalse(sessionRegistry.isOnlineLocally(deviceId));
        assertFalse(brokerService.isRelayOnline(deviceId));
        if (wsSession.isOpen()) {
            wsSession.close();
        }
    }
}
