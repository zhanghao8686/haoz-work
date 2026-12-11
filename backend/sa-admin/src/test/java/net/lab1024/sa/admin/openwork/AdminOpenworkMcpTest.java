package net.lab1024.sa.admin.openwork;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端企业 MCP 连接接口（ResponseDTO + Sa-Token 鉴权）集成测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class AdminOpenworkMcpTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DenOrganizationFacade organizationFacade;

    @Test
    void adminCanManageOrgMcpConnectionsAndSharedCredentials() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        DenOrganizationEntity org = organizationFacade.createOrganization(
                "adm-mcp-" + suffix, "Admin MCP Org", 10, "adm-mcp-" + suffix + "@haoz.work", "Owner", "Pass123456!", 1L);
        String token = StpUtil.createLoginSession("1:1");

        // 1. 查询预设清单
        mockMvc.perform(get("/admin/openwork/den/mcp-connections/presets")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data[0].slug").isNotEmpty());

        // 2. 新建 MCP 连接
        MvcResult saveRes = mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/mcp-connections/save")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"企业知识库 MCP\",\"slug\":\"kb-mcp\",\"endpointUrl\":\"https://mcp.example.com/mcp\",\"authMode\":\"shared_api_key\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.credentialStatus").value("org_credential_missing"))
                .andReturn();
        String connId = objectMapper.readTree(saveRes.getResponse().getContentAsString()).path("data").path("id").asText();

        // 3. 保存共享凭据并验证脱敏无明文泄露
        MvcResult credRes = mockMvc.perform(post("/admin/openwork/den/org/" + org.getId() + "/mcp-connections/" + connId + "/shared-credential")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiKey\":\"sk-admin-mcp-secret-777\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.credentialStatus").value("ready"))
                .andReturn();
        assertThat(credRes.getResponse().getContentAsString()).doesNotContain("sk-admin-mcp-secret-777");

        // 4. 列表查询返回该连接
        mockMvc.perform(get("/admin/openwork/den/org/" + org.getId() + "/mcp-connections")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data[0].id").value(connId));
    }
}
