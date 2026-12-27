package net.lab1024.sa.admin.openwork;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T8.1 sa-admin 企业控制面管理接口（ResponseDTO + Sa-Token）与员工 /invite 激活页集成测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class AdminOpenworkDenControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 登录和退出的日志都不能带出本次签发的会话原值。 */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void sessionLifecycleDoesNotLogToken(CapturedOutput output) {
        String id = "release-test:" + UUID.randomUUID();
        String session = StpUtil.createLoginSession(id);
        StpUtil.logout(id);
        assertTrue(!session.isBlank() && !output.getAll().contains(session), "会话日志必须隐藏凭据");
    }

    @Test
    void shouldManageOrgMembersInvitePagePasswordResetAndPolicyViaResponseDto() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String slug = "adm-org-" + suffix;
        String ownerEmail = "adm-owner-" + suffix + "@haoz.test";
        String memberEmail = "adm-mem-" + suffix + "@haoz.test";
        String orgId = null;

        // 1. 未登录管理接口 -> SmartAdmin 拦截返回 code != 0
        mockMvc.perform(get("/admin/openwork/den/org/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false));

        // 2. 使用超级管理员（ID=1）签发 Sa-Token（模拟 admin-web 已登录态）
        String saLoginId = "1:1";
        String adminToken = StpUtil.createLoginSession(saLoginId);
        int added = jdbcTemplate.update("insert into smart_admin.t_role_menu(role_id,menu_id) select 1,9600 " +
                "where not exists(select 1 from smart_admin.t_role_menu where role_id=1 and menu_id=9600)");

        try {
            // 3. 新建组织（返回标准 ResponseDTO）
            String createBody = mockMvc.perform(post("/admin/openwork/den/org/create")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "slug", slug,
                                    "name", "后台测试组织-" + suffix,
                                    "seatLimit", 10,
                                    "ownerEmail", ownerEmail,
                                    "ownerDisplayName", "Owner",
                                    "ownerPassword", "InitPass123!"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.slug").value(slug))
                    .andReturn().getResponse().getContentAsString();
            orgId = objectMapper.readTree(createBody).path("data").path("id").asText();

            // 4. 邀请成员 -> 拿到 /invite?token=ow_inv_...
            String inviteBody = mockMvc.perform(post("/admin/openwork/den/org/" + orgId + "/members/invite")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", memberEmail, "role", "member"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andReturn().getResponse().getContentAsString();
            JsonNode inviteData = objectMapper.readTree(inviteBody).path("data");
            String inviteToken = inviteData.path("inviteToken").asText();
            assertTrue(inviteData.path("inviteUrl").asText().startsWith("/invite?token=inv_"));

            // 5. 员工打开内置 /invite 页面并提交 /v1/auth/accept-invite 完成自助激活
            mockMvc.perform(get("/invite").param("token", inviteToken))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("激活您的 Haoz Work 账号")));

            String acceptResp = mockMvc.perform(post("/v1/auth/accept-invite")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "token", inviteToken,
                                    "displayName", "新员工张三",
                                    "password", "FirstPass123!"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.organizationId").value(orgId))
                    .andReturn().getResponse().getContentAsString();
            String memberUserId = objectMapper.readTree(acceptResp).path("userId").asText();

            // 6. 管理员重置该员工密码 -> 新密码可登录 /v1/auth/login
            mockMvc.perform(post("/admin/openwork/den/org/" + orgId + "/members/reset-password")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "userId", memberUserId,
                                    "newPassword", "ResetPass999!"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            mockMvc.perform(post("/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "email", memberEmail,
                                    "password", "ResetPass999!"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty());

            // 7. 管理员发布桌面安全策略并查审计日志
            mockMvc.perform(post("/admin/openwork/den/org/" + orgId + "/policy/publish")
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "sandboxOnly", true,
                                    "allowLocalProviderKeys", false,
                                    "policy", Map.of("brandAppName", "Admin Brand")))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.version").value(1));

            mockMvc.perform(get("/admin/openwork/den/org/" + orgId + "/audit-logs")
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.length()").value(1));
        } finally {
            if (added == 1) jdbcTemplate.update("delete from smart_admin.t_role_menu where role_id=1 and menu_id=9600");
            StpUtil.logout(saLoginId);
            if (orgId != null) {
                jdbcTemplate.update("DELETE FROM den.den_audit_log WHERE organization_id = ?", orgId);
                jdbcTemplate.update("DELETE FROM den.den_organization WHERE id = ?", orgId);
            }
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?)", ownerEmail, memberEmail);
        }
    }
}
