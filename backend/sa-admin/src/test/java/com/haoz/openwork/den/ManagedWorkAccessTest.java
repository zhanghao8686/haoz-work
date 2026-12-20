package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.dao.DenOrganizationDao;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.resource.service.DenManagedResourceService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 用真实路由验证组织开关与旧版访问边界。
 *
 * @author haoz
 * @date 2026-12-20
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class ManagedWorkAccessTest {
    @Autowired private MockMvc mvc;
    @Autowired private DenOrganizationDao organizations;
    @Autowired private ObjectMapper json;
    @Autowired private DenAuthService auth;
    @Autowired private DenOrganizationService orgs;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private DenManagedResourceService resources;
    private ManagedKnowledgeFixture sample;
    private String bearer;

    /** 每次使用新的独立身份。 */
    @BeforeEach
    void prepare() {
        sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        bearer = "Bearer " + auth.issueSession(sample.employee(), sample.org(), "desktop");
    }

    /** 仅修改测试组织的服务端策略。 */
    private void policy(String value) throws Exception {
        var org = organizations.selectById(sample.org());
        var flags = json.readTree(org.getFeatureFlagsJson()).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) flags).set("managedWork", json.readTree(value));
        org.setFeatureFlagsJson(flags.toString());
        organizations.updateById(org);
    }

    /** 老端、伪造开关、非布尔标记和切换组织均不得自动启用。 */
    @Test
    void requiresExplicitOrganizationOptIn() throws Exception {
        mvc.perform(get("/v1/kb/list").header("Authorization", bearer).param("knowledgeChat", "true"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("feature_disabled"));
        policy("{\"knowledgeChat\":\"true\"}");
        mvc.perform(get("/v1/kb/list").header("Authorization", bearer)).andExpect(status().isForbidden());
        policy("{\"knowledgeChat\":true}");
        mvc.perform(get("/v1/kb/list").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        String second = "Bearer " + auth.issueSession(sample.namesake(), sample.secondOrg(), "desktop");
        mvc.perform(get("/v1/kb/list").header("Authorization", second)).andExpect(status().isForbidden());
        policy("{\"knowledgeChat\":false}");
        mvc.perform(get("/v1/kb/list").header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get("/v1/mcp-connections").header("Authorization", bearer))
                .andExpect(content().string(not(containsString("haoz-work-kb"))));
        mvc.perform(post("/v1/kb/mcp").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"tools/list\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/v1/me").header("Authorization", bearer)).andExpect(status().isOk());
    }

    /** 不接受调用者声明的写范围，不通过旧清单和插件入口下发未核准内容。 */
    @Test
    void limitsPilotToReadOnlyKnowledge() throws Exception {
        policy("{\"knowledgeChat\":true,\"skills\":true,\"bi\":true}");
        resources.upsertResource(sample.org(), "skill", "test", "hidden-skill", "1",
                Map.of("content", "synthetic-private"), null, true, "test");
        mvc.perform(get("/v1/resources").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("hidden-skill"))))
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/v1/mcp/token").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"scopes\":[\"mcp:write\"]}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/kb/mcp").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"bi_query\"}}"))
                .andExpect(jsonPath("$.error.code").value(-32601));
        for (String path : List.of("/v1/org/resources", "/v1/mcp-connections/discover",
                "/v1/plugins", "/v1/relay/devices/device/dispatch", "/v1/tool-approvals")) {
            mvc.perform(post(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("feature_disabled"));
        }
    }

    /** 管理员即使有平台角色也不能在 C05 未通过时试跑或调阅。 */
    @Test
    void blocksBiBeforeControllerEvenForPlatformAdmin() throws Exception {
        String admin = "Bearer " + StpUtil.createLoginSession("1:1");
        String root = "/admin/openwork/den/org/" + sample.org() + "/bi/";
        for (String path : List.of("logs", "datasources", "datasources/1/golden-sql", "query", "execute-sql")) {
            var request = path.equals("query") || path.equals("execute-sql")
                    ? post(root + path).contentType(MediaType.APPLICATION_JSON).content("{}") : get(root + path);
            mvc.perform(request.header("Authorization", admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.data").doesNotExist())
                    .andExpect(content().string(containsString("未开放")));
        }
    }
}
