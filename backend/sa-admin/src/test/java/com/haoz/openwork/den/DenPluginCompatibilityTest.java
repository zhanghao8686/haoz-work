package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.plugin.domain.form.DenMarketplaceSaveForm;
import com.haoz.openwork.den.module.plugin.service.DenPluginService;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用客户端实际收发的字段核对插件写入边界和新旧市场只读清单。
 *
 * @author haoz
 * @date 2026-12-26
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class DenPluginCompatibilityTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private DenOrganizationFacade organizations;
    @Autowired private DenAuthService auth;
    @Autowired private DenPluginService plugins;
    private String org;
    private String owner;

    /** 每例均在独立非试点组织中验证，避免被试点写入禁令提前拦截。 */
    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        org = organizations.createOrganization("plugin-" + suffix, "插件测试", 3, suffix + "@example.test",
                "负责人", UUID.randomUUID().toString(), 1L).getId();
        String user = organizations.listOrganizationMembers(org).get(0).userId();
        owner = "Bearer " + auth.issueSession(user, org, "desktop");
    }

    /** 不能将新版组件或共享声明丢弃后，按旧协议的默认全员策略新建或覆盖原有插件。 */
    @Test
    void rejectsUnsupportedWritesWithoutChangingExistingPlugins() throws Exception {
        mvc.perform(post("/v1/plugins").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"原有插件","slug":"existing","accessMode":"restricted","manifest":{"label":"保留"}}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").isNotEmpty());
        for (String request : List.of(
                """
                {"name":"draft","components":[{"type":"skill","input":{"metadata":{"name":"草稿"}}}],"orgWide":false}
                """,
                "{\"name\":\"existing\",\"components\":[]}",
                "{\"name\":\"existing\",\"orgWide\":false}",
                "{\"name\":\"existing\",\"orgWide\":true,\"accessMode\":\"restricted\"}",
                "{\"name\":\"existing\",\"components\":null}")) {
            mvc.perform(post("/v1/plugins").header("Authorization", owner)
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("unsupported_plugin_contract"));
        }
        mvc.perform(get("/v1/plugins").header("Authorization", owner))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].accessMode").value("restricted"))
                .andExpect(jsonPath("$.items[0].manifest.label").value("保留"));
    }

    /** 当前客户端把缺失的 items 当成不完整快照，空清单也必须显式返回数组。 */
    @Test
    void returnsAnExplicitEmptyCapabilityInventory() throws Exception {
        mvc.perform(get("/v1/resources/marketplace-capabilities").header("Authorization", owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.capabilities").isEmpty())
                .andExpect(jsonPath("$.marketplaces").isEmpty());
    }

    /** 新旧市场详情使用同一份可见插件，普通成员不能从兼容字段读到受限项。 */
    @Test
    void sharesTheExistingMarketplaceAuthorizationAcrossBothResponseShapes() throws Exception {
        String invite = organizations.inviteMember(org, UUID.randomUUID() + "@example.test", "member", "owner");
        var employee = organizations.acceptInvite(invite, "同事", UUID.randomUUID().toString());
        String member = "Bearer " + auth.issueSession(employee.getUserId(), org, "desktop");
        var form = new DenMarketplaceSaveForm();
        form.setSlug("test");
        form.setName("内部市场");
        String market = plugins.saveMarketplace(org, form, "admin").getId();
        for (String mode : List.of("restricted", "org_all")) {
            mvc.perform(post("/v1/plugins").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("marketplaceId", market, "slug", mode,
                                    "name", mode, "accessMode", mode))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.id").isNotEmpty());
        }
        mvc.perform(get("/v1/marketplaces?status=active&limit=100").header("Authorization", member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.marketplaces[0].id").value(market))
                .andExpect(jsonPath("$.items[0].id").value(market));
        mvc.perform(get("/v1/marketplaces/{id}/resolved", market).header("Authorization", member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(market))
                .andExpect(jsonPath("$.plugins.length()").value(1))
                .andExpect(jsonPath("$.plugins[0].name").value("org_all"))
                .andExpect(jsonPath("$.item.marketplace.id").value(market))
                .andExpect(jsonPath("$.item.marketplace.name").value("内部市场"))
                .andExpect(jsonPath("$.item.plugins.length()").value(1))
                .andExpect(jsonPath("$.item.plugins[0].name").value("org_all"))
                .andExpect(jsonPath("$.item.plugins[0].configObjects").doesNotExist())
                .andExpect(jsonPath("$.item.plugins[0].accessGrants").doesNotExist());
        mvc.perform(get("/v1/marketplaces/{id}/resolved", market).header("Authorization", owner))
                .andExpect(jsonPath("$.plugins.length()").value(2))
                .andExpect(jsonPath("$.item.plugins.length()").value(2));
    }

    /** 真实员工端只认 type 和成员关系 ID，不能用插件正文替代授权或目录。 */
    @Test
    void libraryFollowsGrantRevocationAndResolvesOnlyVisibleFiles() throws Exception {
        String invite = organizations.inviteMember(org, UUID.randomUUID() + "@example.test", "member", "owner");
        var employee = organizations.acceptInvite(invite, "同事", UUID.randomUUID().toString());
        String member = "Bearer " + auth.issueSession(employee.getUserId(), org, "desktop");
        String memberId = employee.getId();
        String body = """
                {"name":"周报","orgWide":false,"components":[{"type":"skill","input":{
                "metadata":{"name":"weekly"},"rawSourceText":"weekly instructions"}}]}
                """;
        mvc.perform(post("/v1/plugins").header("Authorization", member).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        String plugin = postId("/v1/plugins", body);
        String path = "/v1/plugins/" + plugin;
        // 旧客户端只有显式提交空数组才表示清空，字段遗漏不能误删原文件或绑定。
        for (String suffix : List.of("/config-objects", "/mcp-connections")) {
            mvc.perform(post(path + suffix).header("Authorization", owner)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/v1/org").header("Authorization", owner))
                .andExpect(jsonPath("$.members[?(@.id=='" + memberId + "')]").isNotEmpty());
        mvc.perform(get("/v1/me/library").header("Authorization", member))
                .andExpect(jsonPath("$.items").isEmpty());
        String target = json.writeValueAsString(Map.of("orgMembershipId", memberId, "role", "viewer"));
        for (String invalid : List.of("{\"orgMembershipId\":\"missing\",\"role\":\"viewer\"}",
                "{\"teamId\":\"missing\",\"role\":\"viewer\"}", "{\"orgWide\":true,\"role\":\"owner\"}")) {
            mvc.perform(post(path + "/access").header("Authorization", owner)
                    .contentType(MediaType.APPLICATION_JSON).content(invalid)).andExpect(status().is4xxClientError());
        }
        String grant = postId(path + "/access", target);
        assertEquals(grant, postId(path + "/access", target));
        mvc.perform(get(path + "/access").header("Authorization", owner))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].orgMembershipId").value(memberId));
        mvc.perform(get(path + "/access").header("Authorization", member)).andExpect(status().isForbidden());
        mvc.perform(get("/v1/me/library").header("Authorization", member))
                .andExpect(jsonPath("$.items[0].type").value("plugin"))
                .andExpect(jsonPath("$.items[0].id").value(plugin))
                .andExpect(jsonPath("$.items[0].role").value("viewer"))
                .andExpect(jsonPath("$.items[0].componentKinds[0]").value("skill"))
                .andExpect(jsonPath("$.items[0].configObjects").doesNotExist());
        var files = mvc.perform(get(path + "/config-objects").header("Authorization", member))
                .andExpect(jsonPath("$.items[0].configObject.latestVersion.rawSourceText").value("weekly instructions"))
                .andReturn();
        var file = json.readTree(files.getResponse().getContentAsByteArray()).path("items").get(0);
        String versions = "/v1/config-objects/" + file.get("configObjectId").asText() + "/versions";
        String edit = """
                {"input":{"rawSourceText":"new instructions","metadata":{"name":"weekly"}}}
                """;
        mvc.perform(post(versions).header("Authorization", member).contentType(MediaType.APPLICATION_JSON).content(edit))
                .andExpect(status().isForbidden());
        mvc.perform(post(versions).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content(edit))
                .andExpect(status().isOk());
        mvc.perform(get(versions + "/latest").header("Authorization", member))
                .andExpect(jsonPath("$.item.rawSourceText").value("new instructions"));
        mvc.perform(get("/v1/resolved-plugins").param("pluginIds", plugin + ",missing").header("Authorization", member))
                .andExpect(jsonPath("$.plugins." + plugin + ".items[0].pluginId").value(plugin))
                .andExpect(jsonPath("$.failures.missing.status").value(404));
        mvc.perform(delete(path + "/access/" + grant).header("Authorization", owner)).andExpect(status().isOk());
        mvc.perform(get(path + "/config-objects").header("Authorization", member)).andExpect(status().isForbidden());
        mvc.perform(get(versions + "/latest").header("Authorization", member)).andExpect(status().isForbidden());
        mvc.perform(get("/v1/me/library").header("Authorization", member)).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/v1/resolved-plugins").param("pluginIds", plugin).header("Authorization", member))
                .andExpect(jsonPath("$.plugins").isEmpty()).andExpect(jsonPath("$.failures." + plugin + ".status").value(403));
        String wide = postId(path + "/access", "{\"orgWide\":true,\"role\":\"viewer\"}");
        mvc.perform(get("/v1/me/library").header("Authorization", member))
                .andExpect(jsonPath("$.items[0].edges[0].kind").value("org_wide"));
        mvc.perform(delete(path + "/access/" + wide).header("Authorization", owner)).andExpect(status().isOk());
        mvc.perform(get("/v1/me/library").header("Authorization", member)).andExpect(jsonPath("$.items").isEmpty());
    }

    /** 禁止以个人条目伪造授权，连接清单仅包含启用项和可展示字段。 */
    @Test
    void separatesPersonalContentFromAuthorizedConnections() throws Exception {
        mvc.perform(post("/v1/me/library").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"plugin\",\"name\":\"伪造\"}")).andExpect(status().isBadRequest());
        for (boolean enabled : List.of(true, false)) {
            mvc.perform(post("/v1/mcp-connections").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("slug", "docs-" + enabled, "enabled", enabled, "name", "文档",
                            "endpointUrl", "https://docs.example.com/mcp", "authMode", "shared_api_key"))))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/v1/me/library").header("Authorization", owner))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("connection"))
                .andExpect(jsonPath("$.items[0].state").value("needs_admin_setup"))
                .andExpect(jsonPath("$.items[0].oauthConfig").doesNotExist());
    }

    /** 同时核对旧版根字段和当前员工端读取的 item。 */
    private String postId(String path, String body) throws Exception {
        var result = mvc.perform(post(path).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.item.id").isNotEmpty()).andReturn();
        var node = json.readTree(result.getResponse().getContentAsByteArray());
        assertEquals(node.path("id"), node.path("item").path("id"));
        return node.path("id").asText();
    }
}
