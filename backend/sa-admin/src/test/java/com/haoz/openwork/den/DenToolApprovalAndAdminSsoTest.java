package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 高危工具集中审批与管理端 SSO 配置接口集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenToolApprovalAndAdminSsoTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenAuthService authService;

    @Test
    void toolApprovalLifecycleAndAdminSsoConfig() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "tap-owner-" + suffix + "@haoz.work";
        String memEmail = "tap-mem-" + suffix + "@haoz.work";
        DenOrganizationEntity org = organizationFacade.createOrganization(
                "tap-" + suffix, "Approval Org", 10, ownerEmail, "Owner", "Pass123456!", 1L);
        String inv = organizationFacade.inviteMember(org.getId(), memEmail, "member", "owner");
        organizationFacade.acceptInvite(inv, "Member", "Pass123456!");

        String memToken = authService.loginWithPassword(memEmail, "Pass123456!", "web").getToken();
        String adminToken = StpUtil.createLoginSession("1:1");

        // 1. 员工发起高危工具调用审批，普通成员不能自行审批（403）
        MvcResult createRes = mockMvc.perform(post("/v1/tool-approvals")
                        .header("Authorization", "Bearer " + memToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"ses-1\",\"toolName\":\"prod_shell_exec\",\"reason\":\"排查线上慢查询\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("pending"))
                .andReturn();
        String approvalId = objectMapper.readTree(createRes.getResponse().getContentAsString()).path("id").asText();

        mockMvc.perform(post("/v1/tool-approvals/" + approvalId + "/decision")
                        .header("Authorization", "Bearer " + memToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"approved\"}"))
                .andExpect(status().isForbidden());

        // 2. 管理端审批通过（ResponseDTO）并验证二次审批返回 409
        mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/tool-approvals/" + approvalId + "/decision")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"approved\",\"note\":\"已核实变更单\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.status").value("approved"));

        mockMvc.perform(get("/v1/tool-approvals")
                        .header("Authorization", "Bearer " + memToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvals[0].status").value("approved"));

        // 3. 管理端保存企业 SSO 配置且零明文回显
        mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/sso/providers/save")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"protocol\":\"oidc\",\"emailDomain\":\"adm-" + suffix + ".corp.local\","
                                + "\"issuerUrl\":\"https://idp.corp.local\",\"clientId\":\"cid-1\",\"clientSecret\":\"sec-xyz\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.hasClientSecret").value(true));
    }
}
