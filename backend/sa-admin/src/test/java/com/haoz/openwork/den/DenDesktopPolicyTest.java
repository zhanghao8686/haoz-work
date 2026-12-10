package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.policy.domain.entity.DenDesktopPolicyEntity;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T4.1 组织桌面安全策略版本化发布与跨组织隔离测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class DenDesktopPolicyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DenOrganizationService orgService;

    @Autowired
    private DenDesktopPolicyService policyService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldPublishVersionedPolicyDeactivateOldAndIsolateOrgs() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "pol-a-" + suffix + "@haoz.test";
        String emailB = "pol-b-" + suffix + "@haoz.test";
        String emailMember = "pol-m-" + suffix + "@haoz.test";

        DenOrganizationEntity orgA = orgService.createOrganization("pol-a-" + suffix, "策略组织A-" + suffix, 5, emailA, "AdminA", "Pass123456!", 1L);
        DenOrganizationEntity orgB = orgService.createOrganization("pol-b-" + suffix, "策略组织B-" + suffix, 5, emailB, "AdminB", "Pass123456!", 1L);
        String inviteToken = orgService.inviteMember(orgA.getId(), emailMember, "member", "sys");
        orgService.acceptInvite(inviteToken, "MemberA", "Pass123456!");

        try {
            String tokenA = loginAndGetToken(emailA, "Pass123456!");
            String tokenB = loginAndGetToken(emailB, "Pass123456!");
            String tokenMember = loginAndGetToken(emailMember, "Pass123456!");

            // 1. 普通成员无权发布策略 -> 403
            mockMvc.perform(post("/v1/org/desktop-policy")
                            .header("Authorization", "Bearer " + tokenMember)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("sandboxOnly", true, "allowLocalProviderKeys", false))))
                    .andExpect(status().isForbidden());

            // 2. 组织 A 管理员发布 v1（开启仅沙箱、禁止自填 Key）
            mockMvc.perform(post("/v1/org/desktop-policy")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "sandboxOnly", true,
                                    "allowLocalProviderKeys", false,
                                    "policy", Map.of("brandAppName", "Haoz Corp A")))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1))
                    .andExpect(jsonPath("$.active").value(true));

            // 3. 组织 A 管理员发布 v2（关闭仅沙箱、允许自填 Key）-> 旧版本 v1 自动失活
            mockMvc.perform(post("/v1/org/desktop-policy")
                            .header("Authorization", "Bearer " + tokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "sandboxOnly", false,
                                    "allowLocalProviderKeys", true,
                                    "policy", Map.of("brandAppName", "Haoz Corp A v2")))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(2))
                    .andExpect(jsonPath("$.active").value(true));

            List<DenDesktopPolicyEntity> versions = policyService.listVersions(orgA.getId());
            assertEquals(2, versions.size());
            assertEquals(2, versions.get(0).getVersion());
            assertTrue(versions.get(0).getActiveFlag());
            assertEquals(1, versions.get(1).getVersion());
            assertFalse(versions.get(1).getActiveFlag());

            // 4. 组织 A 成员拉取 /v1/me/desktop-config 拿到 v2 最新策略
            mockMvc.perform(get("/v1/me/desktop-config")
                            .header("Authorization", "Bearer " + tokenMember))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(2))
                    .andExpect(jsonPath("$.sandboxOnly").value(false))
                    .andExpect(jsonPath("$.allowCustomProviders").value(true))
                    .andExpect(jsonPath("$.brandAppName").value("Haoz Corp A v2"))
                    .andExpect(jsonPath("$.cloudAutomationsEnabled").value(false));

            // 5. 组织 B 成员拉取 /v1/me/desktop-config 完全隔离（未发布策略 -> version 0，看不到组织 A 的 brandAppName）
            mockMvc.perform(get("/v1/me/desktop-config")
                            .header("Authorization", "Bearer " + tokenB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.brandAppName").doesNotExist());
        } finally {
            jdbcTemplate.update("DELETE FROM den.den_organization WHERE id IN (?, ?)", orgA.getId(), orgB.getId());
            jdbcTemplate.update("DELETE FROM den.den_user WHERE email IN (?, ?, ?)", emailA, emailB, emailMember);
        }
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(body);
        return json.get("token").asText();
    }
}
