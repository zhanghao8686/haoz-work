package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.approval.dao.DenToolApprovalDao;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用真实会话核对员工端协议、组织边界和一次性审批。
 *
 * @author haoz
 * @date 2026-12-27
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class DenToolApprovalContractTest {
    private static final String ROOT = "/v1/tool-approvals";
    private static final String BODY = """
            {"toolName":"send","sessionId":"chat-1","arguments":{"count":2},"reason":"发送测试报告"}
            """;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private DenOrganizationFacade organizations;
    @Autowired private DenOrganizationDao orgDao;
    @Autowired private DenToolApprovalDao dao;
    @Autowired private DenAuditLogService audit;
    @Autowired private DenAuthService auth;
    private String org;
    private String admin;
    private String member;

    /** 隔离组织和申请人，使用合成数据。 */
    @BeforeEach
    void setUp() {
        org = newOrg();
        admin = owner(org);
        member = employee();
    }

    /** 创建独立的非试点组织。 */
    private String newOrg() {
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        return organizations.createOrganization("review-" + suffix, "审批测试", 5, suffix + "@example.test",
                "审批人", UUID.randomUUID().toString(), 1L).getId();
    }

    /** 只给组织实际负责人签发管理员会话。 */
    private String owner(String id) {
        return "Bearer " + auth.issueSession(organizations.listOrganizationMembers(id).get(0).userId(), id, "desktop");
    }

    /** 按真实邀请流程创建普通员工。 */
    private String employee() {
        String invite = organizations.inviteMember(org, UUID.randomUUID() + "@example.test", "member", "owner");
        var user = organizations.acceptInvite(invite, "申请人", UUID.randomUUID().toString());
        return "Bearer " + auth.issueSession(user.getUserId(), org, "desktop");
    }

    /** 提交指定身份和请求体，交由业务鉴权判断。 */
    private ResultActions send(String path, String token, String body) throws Exception {
        return mvc.perform(post(ROOT + path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 返回一张新建申请的编号。 */
    private String apply(String token) throws Exception {
        var response = send("", token, BODY).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("pending"))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(response).path("id").asText();
    }

    /** 审批仅能被授权管理员决定，客户端不得接收调用参数。 */
    @Test
    void permitsExactlyOneMatchingUseAndKeepsBothProtocols() throws Exception {
        String id = apply(member);
        String path = "/" + id + "/decision";
        String once = "{\"decision\":\"allow_once\"}";
        mvc.perform(get("/v1/org").header("Authorization", member))
                .andExpect(jsonPath("$.features.toolPermissions").value(true));
        mvc.perform(get(ROOT).header("Authorization", employee())).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(ROOT).header("Authorization", member))
                .andExpect(jsonPath("$.items[0].context.kind").value("chat"))
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].canDecide").value(false))
                .andExpect(jsonPath("$.items[0].arguments").doesNotExist())
                .andExpect(jsonPath("$.approvals[0].arguments").doesNotExist());
        mvc.perform(get(ROOT).header("Authorization", admin)).andExpect(jsonPath("$.items[0].canDecide").value(true));
        send(path, member, once).andExpect(status().isForbidden());
        send(path, owner(newOrg()), once).andExpect(status().isNotFound());
        send(path, admin, "{\"decision\":\"always_allow\"}").andExpect(status().isBadRequest());
        send(path, admin, once).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("allowed_once"));
        send(path, admin, once).andExpect(status().isConflict());
        mvc.perform(get(ROOT).header("Authorization", member))
                .andExpect(jsonPath("$.approvals[0].status").value("approved"))
                .andExpect(jsonPath("$.items[0].status").value("allowed_once"));
        String use = "/" + id + "/consume";
        send(use, admin, BODY).andExpect(status().is4xxClientError());
        send(use, member, BODY.replace("chat-1", "chat-2")).andExpect(status().isConflict());
        send(use, member, BODY.replace("2", "3")).andExpect(status().isConflict());
        send(use, member, BODY).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("used"));
        send(use, member, BODY).andExpect(status().isConflict());
        for (String action : new String[]{"approved", "used"}) {
            assertEquals(1, audit.listRecent(org, 100).stream().filter(row -> id.equals(row.getTargetId())
                    && row.getAction().equals("tool_approval." + action)).count());
        }
    }

    /** 拒绝、超时和重复决定不能转化成一次性授权。 */
    @Test
    void rejectsExpiredAndClosedRequests() throws Exception {
        String denied = apply(member);
        send("/" + denied + "/decision", admin, "{\"decision\":\"deny\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("denied"));
        send("/" + denied + "/consume", member, BODY).andExpect(status().isConflict());
        String expired = apply(member);
        var row = dao.selectById(expired);
        row.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        dao.updateById(row);
        send("/" + expired + "/decision", admin, "{\"decision\":\"allow_once\"}").andExpect(status().isConflict());
        mvc.perform(get(ROOT).param("status", "expired").header("Authorization", member))
                .andExpect(jsonPath("$.approvals[0].status").value("expired")).andExpect(jsonPath("$.items").isEmpty());
        assertEquals("expired", dao.selectById(expired).getStatus());
        assertEquals(1, audit.listRecent(org, 100).stream().filter(e -> expired.equals(e.getTargetId())
                && e.getAction().equals("tool_approval.expired")).count());
        String own = apply(admin);
        send("/" + own + "/decision", admin, "{\"decision\":\"approved\"}").andExpect(status().isForbidden());
    }

    /** 组织关闭功能后，显式调用 API 也不得绕过开关。 */
    @Test
    void blocksDisabledOrganizations() throws Exception {
        var row = orgDao.selectById(org);
        row.setFeatureFlagsJson("{\"toolPermissions\":false}");
        orgDao.updateById(row);
        mvc.perform(get("/v1/org").header("Authorization", member)).andExpect(jsonPath("$.features.toolPermissions").value(false));
        mvc.perform(get(ROOT).header("Authorization", member)).andExpect(status().isForbidden());
        send("", member, BODY).andExpect(status().isForbidden());
    }
}
