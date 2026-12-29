package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DenOrganizationDao organizations;
    @Autowired private ObjectMapper json;
    @Autowired private DenAuthService auth;
    @Autowired private DenOrganizationService orgs;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private DenManagedResourceService resources;
    private ManagedKnowledgeFixture sample;
    private String bearer;

    /** 对外请求必须明确范围，不能丢掉非法编号后扩大到其他文档。 */
    @Test
    void explicitFileScopeCannotExpand() throws Exception {
        policy("{\"knowledgeChat\":true}");
        var kb = Long.toString(sample.library());
        var doc = Long.toString(sample.document());
        var extra = documents.uploadAndProcessDocument(sample.org(), sample.library(), "差旅报销管理办法.txt",
                "城市 A 住宿限额 777 元".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "direct", 400, 0, null, false, "admin:1", "测试");
        var scope = Map.of("mode", "documents", "kbIds", List.of(kb), "documentIds", List.of(doc));
        search(Map.of("query", "住宿", "scope", scope)).andExpect(status().isOk())
                .andExpect(jsonPath("$.hits.length()").value(1)).andExpect(jsonPath("$.hits[0].documentId").value(doc))
                .andExpect(content().string(not(containsString("777 元")))).andExpect(jsonPath("$.graphEnhanced").value(false));
        search(Map.of("query", "住宿", "scope", Map.of("mode","allAuthorized"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.hits.length()").value(2));
        search(Map.of("query","住宿")).andExpect(status().isBadRequest());
        search(Map.of("query","住宿", "kbIds", List.of("99"), "scope", scope)).andExpect(status().isBadRequest());
        search(Map.of("query","住宿", "scope", Map.of("mode","documents","kbIds",List.of(kb),
                "documentIds",List.of()))).andExpect(status().isBadRequest());
        search(Map.of("query","住宿", "scope", Map.of("mode","documents","kbIds",List.of(kb),
                "documentIds",List.of(doc,"9223372036854775807")))).andExpect(status().isNotFound());
        for (var invalid : List.of("9223372036854775808", kb, 0, false, 1.2)) {
            search(Map.of("query","住宿", "scope", Map.of("mode","kbs","kbIds",List.of(kb, invalid))))
                    .andExpect(status().isBadRequest());
        }
        for (var top : List.of(0, 21, 2.5, "3")) {
            search(Map.of("query","住宿", "topK", top, "scope", scope)).andExpect(status().isBadRequest());
        }
        jdbc.update("update knowledge.kb_document set status='indexing' where id=?", Long.parseLong(extra.get("id").toString()));
        jdbc.update("update knowledge.kb_chunk set enabled=false where document_id=?", sample.document());
        search(Map.of("query","住宿","kbIds",List.of(kb))).andExpect(status().isOk())
                .andExpect(jsonPath("$.hits.length()").value(0));
    }

    /** 使用真实 JSON 反序列化和员工身份。 */
    private org.springframework.test.web.servlet.ResultActions search(Map<String, ?> request) throws Exception {
        return mvc.perform(post("/v1/kb/search").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(request)));
    }

    /** 不先提问即可按版本预览；分页、篡改、停用和失权不能泄漏资料。 */
    @Test
    void previewUsesOnlyVerifiedPublishedParagraphs() throws Exception {
        policy("{\"knowledgeChat\":true}");
        var root = "/v1/kb/" + sample.library() + "/documents";
        var doc = documents.uploadAndProcessDocument(sample.org(), sample.library(), "多段.txt",
                "第 1 条。很长的条款内容。\n".repeat(90).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "direct", 100, 0, null, false, "admin:1", "测试");
        var path = root + "/" + doc.get("id") + "/preview";
        var version = doc.get("docNo").toString();
        String raw = mvc.perform(get(path).param("sourceVersion", version).header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.paragraphs.length()").value(3)).andExpect(jsonPath("$.nextCursor").isString())
                .andExpect(jsonPath("$.paragraphs[0].locator").isNotEmpty())
                .andExpect(content().string(not(containsString("storagePath"))))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var page = json.readTree(raw);
        mvc.perform(get(path).param("sourceVersion", version).param("cursor", page.path("nextCursor").asText())
                .header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.paragraphs[0].chunkId").value(not(page.at("/paragraphs/0/chunkId").asText())));
        mvc.perform(get(path).param("sourceVersion", "old").header("Authorization", bearer))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("source_changed"));
        mvc.perform(get(path).param("sourceVersion", version).param("cursor", "-2").header("Authorization", bearer))
                .andExpect(status().isBadRequest());
        String two = "Bearer " + auth.issueSession(sample.other(), sample.org(), "desktop");
        mvc.perform(get(path).param("sourceVersion", version).header("Authorization", two))
                .andExpect(status().isNotFound()).andExpect(content().string(not(containsString("多段"))));
        mvc.perform(get(root).header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("createUserName"))))
                .andExpect(content().string(not(containsString("replacesDocumentId"))));
        jdbc.update("update knowledge.kb_chunk set enabled=false where document_id=?", Long.parseLong(doc.get("id").toString()));
        mvc.perform(get(path).param("sourceVersion", version).header("Authorization", bearer))
                .andExpect(status().isConflict()).andExpect(content().string(not(containsString("条款内容"))));
    }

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

    /** 先检查组织开关，再向已获准使用知识问答的旧客户端提示升级。 */
    @Test
    void checksOrganizationBeforeClientContractForQuestionsAndHistory() throws Exception {
        for (boolean enabled : List.of(false, true)) {
            policy("{\"knowledgeChat\":" + enabled + "}");
            for (var request : List.of(post("/v1/kb/ask").contentType(MediaType.APPLICATION_JSON).content("{}"),
                    get("/v1/kb/turns"))) {
                mvc.perform(request.header("Authorization", bearer))
                        .andExpect(status().is(enabled ? 426 : 403))
                        .andExpect(jsonPath("$.code").value(enabled ? "client_upgrade_required" : "feature_disabled"));
            }
        }
    }

    /** 管理身份不等于资料授权，跨租户同名用户不能冒用组织头。 */
    @Test
    void verifiesCurrentMembershipAndDoesNotGrantByRank() throws Exception {
        policy("{\"knowledgeChat\":true}");
        String owner = orgs.listOrganizationMembers(sample.org()).stream()
                .filter(m -> m.role().equals("owner")).findFirst().orElseThrow().userId();
        for (String user : List.of(owner, sample.admin(), sample.other())) {
            String token = "Bearer " + auth.issueSession(user, sample.org(), "desktop");
            mvc.perform(get("/v1/kb/list").header("Authorization", token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
            mvc.perform(get("/v1/kb/{id}/documents", sample.library()).header("Authorization", token))
                    .andExpect(status().isNotFound()).andExpect(content().string(not(containsString("差旅"))));
        }
        String other = "Bearer " + auth.issueSession(sample.namesake(), sample.secondOrg(), "desktop");
        mvc.perform(get("/v1/kb/list").header("Authorization", other).header("x-openwork-org-id", sample.org()))
                .andExpect(status().isForbidden());
        assertThatThrownBy(() -> resources.getResourceSnapshot(sample.org(), sample.namesake()))
                .isInstanceOf(DenApiException.class);
        String member = orgs.requireActiveMembership(sample.org(), sample.employee()).getId();
        mvc.perform(get("/v1/resources").header("Authorization", bearer))
                .andExpect(jsonPath("$.orgMemberId").value(member));
        jdbc.update("UPDATE den.den_user SET status='disabled' WHERE id=?", sample.employee());
        mvc.perform(get("/v1/kb/list").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        assertThatThrownBy(() -> libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", null, false))
                .isInstanceOf(DenApiException.class);
    }

    /** 明确空集、错误模式和混入无权 ID 都不能扩大为可读目录。 */
    @Test
    void refusesAmbiguousScopesAndCombinesGrants() throws Exception {
        policy("{\"knowledgeChat\":true}");
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", List.of(), false)).isEmpty();
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member",
                List.of(sample.library(), Long.MAX_VALUE), false)).isEmpty();
        mvc.perform(post("/v1/kb/search").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"城市\",\"kbIds\":[]}"))
                .andExpect(status().isBadRequest());
        assertThatThrownBy(() -> libraries.createKb(sample.org(), Map.of("name", "错误模式",
                "visibility", "unknown"), "admin:1", "测试")).isInstanceOf(DenApiException.class);
        libraries.createKb(sample.org(), Map.of("name", "无人", "visibility", "restricted"), "admin:1", "测试");
        libraries.createKb(sample.org(), Map.of("name", "双来源", "visibility", "restricted",
                "roles", List.of("member"), "memberIds", List.of(sample.employee())), "admin:1", "测试");
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", null, false))
                .hasSize(2).doesNotHaveDuplicates();
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.admin(), "member", null, false)).isEmpty();
    }

    /** 即使平台账号带管理员标志，也不能忽略内容管理资格或目标组织状态。 */
    @Test
    void requiresExplicitContentManagementPermission() throws Exception {
        String token = "Bearer " + StpUtil.createLoginSession("1:1");
        String root = "/admin/openwork/den/org/" + sample.org() + "/kbs";
        jdbc.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=9931");
        mvc.perform(get(root).header("Authorization", token)).andExpect(jsonPath("$.ok").value(true));
        for (String suffix : List.of("/documents", "/documents/" + sample.document() + "/chunks")) {
            mvc.perform(get(root + "/" + sample.library() + suffix).header("Authorization", token))
                    .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.data").doesNotExist());
        }
        mvc.perform(post(root + "/hit-test").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\":\"城市\"}")).andExpect(jsonPath("$.ok").value(false));
        jdbc.update("UPDATE den.den_organization SET status='suspended' WHERE id=?", sample.org());
        mvc.perform(get(root).header("Authorization", token)).andExpect(jsonPath("$.ok").value(false));
    }

    /** 管理试跑必须绑定真实操作人和单库，不能按调用方传入身份切换。 */
    @Test
    void hitTestReportsVerifiedVersionAndOperator() throws Exception {
        policy("{\"knowledgeChat\":true}");
        String token = "Bearer " + StpUtil.createLoginSession("1:1");
        String root = "/admin/openwork/den/org/" + sample.org() + "/kbs/hit-test";
        var ids = List.of(Long.toString(sample.library()));
        mvc.perform(post(root).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("query", "住宿", "kbIds", ids, "mode", "keyword"))))
                .andExpect(jsonPath("$.ok").value(true)).andExpect(jsonPath("$.data.operator").value("admin:1"))
                .andExpect(jsonPath("$.data.kbId").value(ids.get(0))).andExpect(jsonPath("$.data.hits[0].locator").isNotEmpty())
                .andExpect(jsonPath("$.data.hits[0].sourceVersion").isNotEmpty());
        for (var body : List.of(Map.of("query", "  ", "kbIds", ids), Map.of("query", "住宿", "kbIds", List.of("xx")),
                Map.of("query", "住宿", "kbIds", ids, "userId", sample.employee()),
                Map.of("query", "住宿", "kbIds", ids, "mode", "wrong"))) {
            mvc.perform(post(root).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(body))).andExpect(jsonPath("$.ok").value(false))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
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
        // 模拟迁移前尚未核准的技能，不以新服务伪造历史资源。
        jdbc.update("""
                INSERT INTO den.den_managed_resource(id,organization_id,resource_type,resource_key,name,payload_json)
                VALUES (?,?,'skill','test','hidden-skill','{"visibility":"all_members","scriptlessVerified":true,"content":"synthetic-private"}')
                """, "res_" + java.util.UUID.randomUUID(), sample.org());
        mvc.perform(get("/v1/resources").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("hidden-skill"))))
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/v1/mcp/token").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"scopes\":[\"mcp:write\"]}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/kb/mcp").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":1,\"method\":\"tools/list\"}"))
                .andExpect(jsonPath("$.result.tools").isNotEmpty())
                .andExpect(content().string(not(containsString("bi_query"))));
        mvc.perform(post("/v1/kb/mcp").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"bi_query\"}}"))
                .andExpect(jsonPath("$.error.code").value(-32601));
        for (String path : List.of("/v1/org/resources", "/v1/mcp-connections/discover",
                "/v1/plugins", "/v1/relay/devices/device/dispatch", "/v1/tool-approvals")) {
            mvc.perform(post(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("feature_disabled"));
        }
    }

    /** 即使超管有菜单权限，试点组织也不能通过直调、历史或手工重跑访问未开放的问数。 */
    @Test
    void blocksBiAcrossManagedOrganizations() throws Exception {
        String admin = "Bearer " + StpUtil.createLoginSession("1:1");
        String root = "/admin/openwork/den/org/" + sample.org() + "/bi/";
        for (boolean enabled : List.of(true, false)) {
            policy("{\"knowledgeChat\":" + enabled + ",\"bi\":true}");
            for (String route : List.of("datasources", "logs", "datasources/1/golden-sql")) {
                mvc.perform(get(root + route).header("Authorization", admin))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(false))
                        .andExpect(jsonPath("$.msg").value("当前组织未开放此功能"))
                        .andExpect(jsonPath("$.data").doesNotExist());
            }
            for (String route : List.of("query", "execute-sql", "datasources/1/sync-schema")) {
                mvc.perform(post(root + route).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                                .content("{\"datasourceId\":1,\"question\":\"净额\",\"sql\":\"SELECT 1\"}"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(false))
                        .andExpect(jsonPath("$.msg").value("当前组织未开放此功能"))
                        .andExpect(jsonPath("$.data").doesNotExist());
            }
        }
        mvc.perform(get("/admin/openwork/den/org/" + sample.secondOrg() + "/bi/datasources").header("Authorization", admin))
                .andExpect(jsonPath("$.ok").value(true));
    }

    /** 未纳入试点的活跃组织继续按既有菜单权限使用问数。 */
    @Test
    void requiresExplicitPermissionAndActiveOrgForBi() throws Exception {
        String admin = "Bearer " + StpUtil.createLoginSession("1:1");
        String root = "/admin/openwork/den/org/" + sample.org() + "/bi/";
        mvc.perform(get(root + "datasources").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
        jdbc.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN (9933, 9934)");
        mvc.perform(get(root + "datasources").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.data").doesNotExist());
    }
}
