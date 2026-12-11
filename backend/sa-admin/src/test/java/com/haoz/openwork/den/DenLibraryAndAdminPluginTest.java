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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 员工个人资料库云端同步（/v1/me/library）与管理端企业插件接口集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenLibraryAndAdminPluginTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenAuthService authService;

    @Test
    void personalLibrarySyncAndAdminPluginManagement() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String emailA = "lib-a-" + suffix + "@haoz.work";
        String emailB = "lib-b-" + suffix + "@haoz.work";
        DenOrganizationEntity org = organizationFacade.createOrganization(
                "lib-" + suffix, "Lib Org", 10, emailA, "User A", "Pass123456!", 1L);
        String inv = organizationFacade.inviteMember(org.getId(), emailB, "member", "owner");
        organizationFacade.acceptInvite(inv, "User B", "Pass123456!");

        String tokenA = authService.loginWithPassword(emailA, "Pass123456!", "web").getToken();
        String tokenB = authService.loginWithPassword(emailB, "Pass123456!", "web").getToken();

        // 1. 员工 A 保存个人资料库条目，员工 B 不可见且不能越权删除
        MvcResult createRes = mockMvc.perform(post("/v1/me/library")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemType\":\"skill\",\"name\":\"周报生成技能\",\"content\":{\"prompt\":\"总结本周进展\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn();
        String itemId = objectMapper.readTree(createRes.getResponse().getContentAsString()).path("id").asText();

        mockMvc.perform(get("/v1/me/library")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(itemId))
                .andExpect(jsonPath("$.skills[0].id").value(itemId));

        mockMvc.perform(get("/v1/me/library")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        mockMvc.perform(delete("/v1/me/library/" + itemId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/v1/me/library/" + itemId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk());

        // 2. 管理端接口（ResponseDTO + Sa-Token）创建市场与插件
        String adminToken = StpUtil.createLoginSession("1:1");
        mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/marketplaces/save")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"ops-market\",\"name\":\"运维插件市场\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/plugins/save")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"slug\":\"sql-helper\",\"name\":\"SQL 诊断助手\",\"accessMode\":\"org_all\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
    }
}
