package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.plugin.domain.form.DenMarketplaceSaveForm;
import com.haoz.openwork.den.module.plugin.domain.vo.DenMarketplaceVO;
import com.haoz.openwork.den.module.plugin.service.DenPluginService;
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
 * 企业插件全生命周期、按成员细粒度授权与内部插件市场集成测试。
 */
@SpringBootTest(classes = net.lab1024.sa.admin.AdminApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class DenPluginAndMarketplaceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Autowired
    private DenAuthService authService;

    @Autowired
    private DenPluginService pluginService;

    @Test
    void pluginLifecycleRestrictedAccessAndMarketplaceResolve() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String ownerEmail = "plg-owner-" + suffix + "@haoz.work";
        String memberEmail = "plg-mem-" + suffix + "@haoz.work";
        DenOrganizationEntity org = organizationFacade.createOrganization(
                "plg-" + suffix, "Plugin Org", 10, ownerEmail, "Owner", "Pass123456!", 1L);
        String inv = organizationFacade.inviteMember(org.getId(), memberEmail, "member", "owner");
        DenOrganizationMemberEntity member = organizationFacade.acceptInvite(inv, "Member", "Pass123456!");

        String ownerToken = authService.loginWithPassword(ownerEmail, "Pass123456!", "web").getToken();
        String memberToken = authService.loginWithPassword(memberEmail, "Pass123456!", "web").getToken();

        // 1. 创建企业内部市场
        DenMarketplaceSaveForm mForm = new DenMarketplaceSaveForm();
        mForm.setSlug("eng-market");
        mForm.setName("研发工具市场");
        mForm.setDescription("内部研发提效插件");
        DenMarketplaceVO market = pluginService.saveMarketplace(org.getId(), mForm, "admin");

        // 2. 创建受限访问（restricted）插件并挂载到市场
        MvcResult createRes = mockMvc.perform(post("/v1/plugins")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"marketplaceId\":\"" + market.getId()
                                + "\",\"slug\":\"sec-audit\",\"name\":\"安全审计插件\",\"accessMode\":\"restricted\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn();
        String pluginId = objectMapper.readTree(createRes.getResponse().getContentAsString()).path("id").asText();

        // 3. 未授权前：普通成员不可见且 /resolved 返回 403
        mockMvc.perform(get("/v1/resolved-plugins")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plugins").isEmpty());

        mockMvc.perform(get("/v1/plugins/" + pluginId + "/resolved")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        // 4. 管理员授权给该成员后：成员立即可见且市场解析包含该插件
        MvcResult grantRes = mockMvc.perform(post("/v1/plugins/" + pluginId + "/access")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectType\":\"user\",\"subjectId\":\"" + member.getUserId() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn();
        String grantId = objectMapper.readTree(grantRes.getResponse().getContentAsString()).path("id").asText();

        mockMvc.perform(get("/v1/marketplaces/" + market.getId() + "/resolved")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plugins[0].id").value(pluginId));

        // 5. 归档后不可见，恢复后恢复可见，撤销授权后再次不可见
        mockMvc.perform(post("/v1/plugins/" + pluginId + "/archive")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("archived"));

        mockMvc.perform(get("/v1/resolved-plugins")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plugins").isEmpty());

        mockMvc.perform(post("/v1/plugins/" + pluginId + "/restore")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("active"));

        mockMvc.perform(delete("/v1/plugins/" + pluginId + "/access/" + grantId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        mockMvc.perform(get("/v1/resolved-plugins")
                        .header("Authorization", "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plugins").isEmpty());
    }
}
