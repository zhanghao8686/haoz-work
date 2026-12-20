package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import jakarta.annotation.Resource;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T3.3a 控制面账号登录、会话与组织上下文 MockMvc + 真实 PG 契约测试。
 *
 * @author haoz
 * @date 2026-12-10
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class DenAuthContractTest {

    @Resource
    private MockMvc mockMvc;

    @Resource
    private ObjectMapper objectMapper;

    @Resource
    private DenOrganizationFacade organizationFacade;

    @Test
    void shouldEnforceLoginOrgIsolationAndRevocation() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "alice-" + suffix + "@test.local";

        DenOrganizationEntity orgA = organizationFacade.createOrganization(
                "auth-a-" + suffix, "Auth Org A", 10, "owner-a-" + suffix + "@test.local", "Owner A", "OwnerPass1!", 1L);
        DenOrganizationEntity orgB = organizationFacade.createOrganization(
                "auth-b-" + suffix, "Auth Org B", 10, "owner-b-" + suffix + "@test.local", "Owner B", "OwnerPass1!", 1L);

        String inv = organizationFacade.inviteMember(orgA.getId(), emailA, "member", "owner");
        DenOrganizationMemberEntity memberA = organizationFacade.acceptInvite(inv, "Alice", "AlicePass1!");

        // 1. 未登录 /v1/me 返回真实 HTTP 401（非 ResponseDTO 200）
        mockMvc.perform(get("/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthorized"));

        // 2. 公开接口 /v1/app-version 无需登录
        mockMvc.perform(get("/v1/app-version"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value("1.0.0"));

        // 3. 错误密码登录返回 401
        mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", emailA, "password", "WrongPass!"))))
                .andExpect(status().isUnauthorized());

        // 4. 正确密码登录获取 Bearer Token
        MvcResult loginRes = mockMvc.perform(post("/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", emailA, "password", "AlicePass1!", "clientType", "web"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(emailA))
                .andExpect(jsonPath("$.activeOrgId").value(orgA.getId()))
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginRes.getResponse().getContentAsString());
        String token = loginJson.get("token").asText();
        assertTrue(token.startsWith("ow_ses_"));

        // 5. 携带 Token 查询 /v1/me、/v1/me/orgs、/v1/org
        mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(emailA));

        mockMvc.perform(get("/v1/me/orgs").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeOrgId").value(orgA.getId()))
                .andExpect(jsonPath("$.orgs[0].slug").value(orgA.getSlug()));

        mockMvc.perform(get("/v1/org").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.id").value(orgA.getId()))
                .andExpect(jsonPath("$.featureFlags.cloudInstance").value(false));

        // 6. 越权切换至组织 B 返回 403
        mockMvc.perform(post("/v1/me/active-organization")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("organizationId", orgB.getId()))))
                .andExpect(status().isForbidden());

        // 7. 撤销成员资格时同步吊销登录会话，原 Token 未认证（401）。
        organizationFacade.revokeMember(orgA.getId(), memberA.getUserId());
        mockMvc.perform(get("/v1/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
}
