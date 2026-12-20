package com.haoz.openwork.den;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.den.module.kb.controller.DenKbController;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.mcp.controller.DenMcpConnectionController;
import com.haoz.openwork.den.module.mcp.domain.vo.DenMcpConnectionListVO;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 T3.1 内置标准 MCP 端点（POST /v1/kb/mcp）、客户端知识库列表权限隔离与自动下发内置 MCP 连接。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class)
class DenKbMcpControllerTest {
    @Autowired private DenOrganizationService orgs;
    @Autowired private JdbcTemplate jdbc;

    @Autowired
    private KbBaseService kbBaseService;

    @Autowired
    private KbIngestionService kbIngestionService;

    @Autowired
    private DenKbController denKbController;

    @Autowired
    private DenMcpConnectionController mcpConnectionController;

    @AfterEach
    void clearCtx() {
        DenRequestContextHolder.clear();
    }

    @Test
    @Transactional
    @SuppressWarnings("unchecked")
    void shouldExposeMcpToolsAndEnforcePermissionAndAutoAttachBuiltinConnection() {
        String name = UUID.randomUUID().toString().substring(0, 10);
        String password = UUID.randomUUID().toString();
        String orgId = orgs.createOrganization("kb-" + name, "知识组织", 5,
                "owner-" + name + "@example.test", "负责人", password, 1L).getId();
        String adminId = orgs.acceptInvite(orgs.inviteMember(orgId, "a-" + name + "@example.test", "admin", "test"),
                "管理员", password).getUserId();
        String memberId = orgs.acceptInvite(orgs.inviteMember(orgId, "m-" + name + "@example.test", "member", "test"),
                "员工", password).getUserId();
        jdbc.update("UPDATE den.den_organization SET feature_flags_json = " +
                "'{\"managedWork\":{\"knowledgeChat\":true}}'::jsonb WHERE id = ?", orgId);

        Map<String, Object> publicKb = kbBaseService.createKb(orgId, Map.of(
                "name", "全员办公制度库",
                "visibility", "all_members",
                "mcpEnabled", true), adminId, "Admin");
        Map<String, Object> secretKb = kbBaseService.createKb(orgId, Map.of(
                "name", "核心薪资保密库",
                "visibility", "restricted",
                "roles", List.of("admin"),
                "mcpEnabled", true), adminId, "Admin");

        Long publicKbId = Long.parseLong(String.valueOf(publicKb.get("id")));
        Long secretKbId = Long.parseLong(String.valueOf(secretKb.get("id")));

        try {
            var travel = kbIngestionService.uploadAndProcessDocument(
                    orgId, publicKbId, "travel.md",
                    "# 出差住宿标准\n一线城市出差住宿上限为每天 600 元，需开具增值税专用发票。".getBytes(StandardCharsets.UTF_8),
                    "direct", 400, 50, null, false, adminId, "Admin");
            kbIngestionService.uploadAndProcessDocument(
                    orgId, secretKbId, "bonus.md",
                    "# 年终奖基数\n核心高管年终奖保密系数为 12 个月薪资。".getBytes(StandardCharsets.UTF_8),
                    "direct", 400, 50, null, false, adminId, "Admin");

            // 1. 普通员工身份调用 MCP initialize / tools/list / tools/call
            DenRequestContextHolder.set(DenRequestContext.builder()
                    .organizationId(orgId)
                    .userId(memberId)
                    .role("member")
                    .email("member@haoz.work")
                    .build());

            Map<String, Object> initResp = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 1, "method", "initialize"));
            Map<String, Object> initResult = (Map<String, Object>) initResp.get("result");
            assertEquals("2024-11-05", initResult.get("protocolVersion"));

            Map<String, Object> listResp = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 2, "method", "tools/list"));
            List<Map<String, Object>> tools = (List<Map<String, Object>>) ((Map<String, Object>) listResp.get("result")).get("tools");
            assertTrue(tools.stream().anyMatch(t -> "kb_list".equals(t.get("name"))));
            assertTrue(tools.stream().anyMatch(t -> "kb_search".equals(t.get("name"))));

            for (var args : List.of(Map.of("query", "住宿"), Map.of("query", "住宿", "kbIds", List.of(publicKbId, secretKbId)))) {
                var denied = denKbController.handleMcp(Map.of("jsonrpc", "2.0", "id", 6, "method", "tools/call",
                        "params", Map.of("name", "kb_search", "arguments", args)));
                assertEquals(true, ((Map<?,?>) denied.get("result")).get("isError"));
                assertFalse(denied.toString().contains("600 元"));
            }
            var all = Map.of("mode", "allAuthorized");
            // 普通员工查保密词 -> 0 命中
            Map<String, Object> secretCall = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 3, "method", "tools/call",
                    "params", Map.of("name", "kb_search", "arguments", Map.of("query", "高管年终奖保密系数", "topK", 5, "scope", all))));
            Map<String, Object> secretStructured = (Map<String, Object>) ((Map<String, Object>) secretCall.get("result")).get("structuredContent");
            List<?> secretHits = (List<?>) secretStructured.get("hits");
            assertTrue(secretHits.isEmpty(), "普通员工通过 MCP 不得检索到受限保密库");

            // 普通员工查全员制度 -> 命中
            kbIngestionService.uploadAndProcessDocument(orgId, publicKbId, "travel.md",
                    "出差住宿上限 800 元".getBytes(StandardCharsets.UTF_8), "direct", 400, 50, null, false, adminId, "Admin");
            var files = Map.of("mode", "documents", "kbIds", List.of(publicKbId), "documentIds", List.of(travel.get("id")));
            Map<String, Object> publicCall = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 4, "method", "tools/call",
                    "params", Map.of("name", "kb_search", "arguments", Map.of("query", "出差住宿上限 600 元", "topK", 5, "scope", files))));
            Map<String, Object> publicStructured = (Map<String, Object>) ((Map<String, Object>) publicCall.get("result")).get("structuredContent");
            List<?> publicHits = (List<?>) publicStructured.get("hits");
            assertEquals(1, publicHits.size());
            assertTrue(publicHits.toString().contains("600 元"));
            assertFalse(publicCall.toString().contains("800 元"));

            // 客户端 /v1/kb/list 仅返回 1 个全员库
            Map<String, Object> clientList = denKbController.listAuthorizedKbs();
            assertEquals(1, clientList.get("total"));

            // 客户端 /v1/mcp-connections?scope=usable 自动包含内置 haoz-work-kb
            MockHttpServletRequest mockReq = new MockHttpServletRequest();
            mockReq.setScheme("http");
            mockReq.setServerName("localhost");
            mockReq.setServerPort(1024);
            DenMcpConnectionListVO mcpList = mcpConnectionController.listConnections("usable", mockReq);
            assertNotNull(mcpList.getConnections());
            assertTrue(mcpList.getConnections().stream().anyMatch(c ->
                    "haoz-work-kb".equals(c.getSlug())
                            && "http://localhost:1024/v1/kb/mcp".equals(c.getEndpointUrl())
                            && c.isEnabled()));

            // 2. 管理员身份通过 MCP 检索保密库 -> 正常命中
            DenRequestContextHolder.set(DenRequestContext.builder()
                    .organizationId(orgId)
                    .userId(adminId)
                    .role("admin")
                    .email("admin@haoz.work")
                    .build());
            Map<String, Object> adminSecretCall = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 5, "method", "tools/call",
                    "params", Map.of("name", "kb_search", "arguments", Map.of("query", "高管年终奖保密系数", "topK", 5, "scope", all))));
            Map<String, Object> adminStructured = (Map<String, Object>) ((Map<String, Object>) adminSecretCall.get("result")).get("structuredContent");
            List<?> adminHits = (List<?>) adminStructured.get("hits");
            assertFalse(adminHits.isEmpty(), "管理员应可检索到保密库");
        } finally {
            kbBaseService.deleteKb(orgId, publicKbId, adminId, "Admin");
            kbBaseService.deleteKb(orgId, secretKbId, adminId, "Admin");
        }
    }
}
