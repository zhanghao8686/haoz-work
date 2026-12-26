package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实后台保存 → 员工快照 → 登录终端回执 → 撤回，使用独立测试组织。 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class WorkResourceDistributionTest {
    @Autowired private DenOrganizationService orgs;
    @Autowired private DenAuthService auth;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private ManagedKnowledgeFixture sample;
    private String admin, employee, other, root;

    /** 为当前测试的两个成员创建相互独立的会话。 */
    @BeforeEach
    void prepare() {
        sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        employee = "Bearer " + auth.issueSession(sample.employee(), sample.org(), "desktop");
        other = "Bearer " + auth.issueSession(sample.other(), sample.org(), "desktop");
        root = "/admin/openwork/den/org/" + sample.org() + "/resources";
        admin = StpUtil.createLoginSession("1:1");
        jdbc.update("""
                INSERT INTO smart_admin.t_role_menu(role_id,menu_id)
                SELECT 1,m.menu_id FROM smart_admin.t_menu m WHERE
                (m.api_perms LIKE '%openwork:resource:%' OR m.api_perms='openwork:org:query')
                AND NOT EXISTS (SELECT FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=m.menu_id)
                """);
        jdbc.update("""
                UPDATE den.den_organization SET feature_flags_json=
                '{"managedWork":{"knowledgeChat":true,"templates":true,"skills":true}}'::jsonb WHERE id=?
                """, sample.org());
    }

    /** 登出本例生成的后台登录态。 */
    @AfterEach
    void logout() {
        if (admin != null) StpUtil.logoutByTokenValue(admin);
    }

    /** 构造仅分给甲一的中文变量模板。 */
    private Map<String, Object> template() {
        return new LinkedHashMap<>(Map.of("resourceType","prompt", "resourceKey","travel", "name","差旅核对",
                "version","1.0.0", "enabled",true, "expectedRevision","0",
                "payload", Map.of("schemaVersion",1, "kind","template", "description","按城市核对",
                        "content","核对{{城市}}的住宿费用", "example","城市 A",
                        "variables",List.of(Map.of("key","城市","type","text","required",true))),
                "access", Map.of("mode","restricted","userIds",List.of(sample.employee()),"roles",List.of())));
    }

    /** 请求后台接口，调用方继续检查业务码。 */
    private JsonNode submit(String path, Map<String, Object> body) throws Exception {
        return json.readTree(mvc.perform(post(root + path).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    /** 从真实员工请求读取清单，不能用管理端响应替代。 */
    private JsonNode snapshot(String token) throws Exception {
        return json.readTree(mvc.perform(get("/v1/resources").header("Authorization", token)
                        .header("X-Work-Contract","managed-v1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    /** 授权清单不暴露 ACL 或正文；旧摘要失效，重复提交不涨版本。 */
    @Test
    void distributeAndRevoke() throws Exception {
        var form = template();
        var created = submit("/upsert", form);
        assertThat(created.at("/data/revision").asText()).isEqualTo("1");
        String id = created.at("/data/id").asText();
        assertThat(submit("/upsert", form).path("code").asInt()).isEqualTo(30902);
        form.put("id",id);
        form.put("expectedRevision","1");
        assertThat(submit("/upsert",form).at("/data/revision").asText()).isEqualTo("1");
        var first = snapshot(employee);
        assertThat(first.at("/resources/prompts/0/id").asText()).isEqualTo(id);
        assertThat(first.toString()).doesNotContain("核对{{城市}}","userIds","roles","payload");
        assertThat(snapshot(other).toString()).doesNotContain(id);
        mvc.perform(get("/v1/resources/" + id).header("Authorization", employee)
                .header("X-Work-Contract", "managed-v1").param("revision","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").value("核对{{城市}}的住宿费用"));
        mvc.perform(get("/v1/resources/" + id).header("Authorization", other)
                .header("X-Work-Contract", "managed-v1").param("revision","0")).andExpect(status().isNotFound());
        var ack = Map.of("revision",first.path("revision").asText(),"state","applied","clientVersion","1.0.0");
        mvc.perform(post("/v1/resources/ack").header("Authorization",employee).header("X-Work-Contract","managed-v1")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(ack))).andExpect(status().isOk());
        mvc.perform(get(root + "/effective-access").header("Authorization","Bearer " + admin)
                        .param("kind","prompt").param("id",id))
                .andExpect(jsonPath("$.data.targetMembers").value(1)).andExpect(jsonPath("$.data.appliedSessions").value(1));
        var empty = Map.of("mode","restricted","userIds",List.of(),"roles",List.of());
        var preview = Map.<String,Object>of("mode","access","kind","prompt","id",id,"expectedRevision","1","access",empty);
        assertThat(submit("/preview",preview).at("/data/removed").asInt()).isOne();
        var update = new LinkedHashMap<String,Object>(Map.of("id", id,"resourceType","prompt","expectedRevision","1",
                "action","setAccess","access",empty));
        assertThat(submit("/upsert",update).path("ok").asBoolean()).isFalse();
        update.put("confirmEmpty",true);
        assertThat(submit("/upsert",update).at("/data/revision").asText()).isEqualTo("2");
        assertThat(snapshot(employee).toString()).doesNotContain(id);
        assertThat(submit("/upsert",form).path("code").asInt()).isEqualTo(30902);
        mvc.perform(post("/v1/resources/ack").header("Authorization",employee).header("X-Work-Contract","managed-v1")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(ack))).andExpect(status().isConflict());
    }


    /** 验证分页摘要、分型详情、角色交集及目录权限缺失时的最小返回。 */
    @Test
    void limitsAdministrationToExplicitRoles() throws Exception {
        var form = template();
        var created = submit("/upsert",form);
        String id = created.at("/data/id").asText();
        mvc.perform(get("/admin/openwork/den/resources/context").header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.data.manage").value(true)).andExpect(jsonPath("$.data.directory").value(true));
        mvc.perform(get(root).header("Authorization","Bearer " + admin).param("view","manage")
                        .param("resourceType","template").param("status","enabled").param("keyword","差旅"))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.list[0].id").value(id))
                .andExpect(jsonPath("$.data.list[0].payload").doesNotExist()).andExpect(jsonPath("$.data.list[0].access").doesNotExist());
        mvc.perform(get(root + "/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.data.payload.kind").value("template"))
                .andExpect(jsonPath("$.data.access.userIds[0]").value(sample.employee()));
        jdbc.update("""
                DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN
                (SELECT menu_id FROM smart_admin.t_menu WHERE api_perms='openwork:org:query')
                """);
        mvc.perform(get(root + "/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.data.access.userIds").doesNotExist());
        mvc.perform(get(root + "/effective-access").header("Authorization","Bearer " + admin)
                        .param("kind","prompt").param("id",id)).andExpect(jsonPath("$.ok").value(false));
        form.put("id",id);
        form.put("expectedRevision","1");
        assertThat(submit("/upsert",form).path("ok").asBoolean()).isFalse();
        form.put("access",Map.of("mode","restricted","roles",List.of("admin")));
        assertThat(submit("/upsert",form).at("/data/revision").asText()).isEqualTo("2");
        assertThat(snapshot(employee).toString()).contains(id);
        jdbc.update("""
                DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN
                (SELECT menu_id FROM smart_admin.t_menu WHERE api_perms LIKE '%openwork:resource:save%')
                """);
        mvc.perform(get(root + "/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.data").doesNotExist());
        assertThat(submit("/preview",Map.of("mode","template","payload",form.get("payload"),
                "values",Map.of("城市","A"))).path("ok").asBoolean()).isFalse();
    }

    /** 离职清理个人规则，关闭、错误配置和跨组织用户都不能扩大可见范围。 */
    @Test
    void clearsDepartedAccountsAndNeverAssumesEveryone() throws Exception {
        for (Object invalid : List.of(Map.of("mode","legacy","roles",List.of()),
                Map.of("mode","restricted","roles",List.of(),"userIds",List.of(sample.namesake())),
                Map.of("mode","all_members","roles",List.of("admin")),
                Map.of("mode","restricted","roles",List.of(),"userIds",List.of(sample.employee()),
                        "memberIds",List.of(sample.other())))) {
            var denied = template();
            denied.put("access",invalid);
            assertThat(submit("/upsert",denied).path("ok").asBoolean()).isFalse();
        }
        var form = template();
        form.remove("enabled");
        var created = submit("/upsert",form);
        assertThat(created.at("/data/enabled").asBoolean(true)).isFalse();
        String id = created.at("/data/id").asText();
        assertThat(snapshot(employee).toString()).doesNotContain(id);
        var request = Map.<String,Object>of("id",id,"resourceType","prompt","expectedRevision","1","action","enable");
        assertThat(submit("/upsert",request).at("/data/revision").asText()).isEqualTo("2");
        assertThat(snapshot(employee).toString()).contains(id);
        orgs.revokeMember(sample.org(),sample.employee());
        mvc.perform(get(root + "/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.data.access.userIds").isEmpty()).andExpect(jsonPath("$.data.revision").value("3"));
        assertThat(snapshot(other).toString()).doesNotContain(id);
    }

    /** 未核准的历史记录即使声明全员也不能被清单、详情或启用操作读取。 */
    @Test
    void isolatesLegacyPayloadAndAllowsOnlyReviewedImports() throws Exception {
        String id = "res_" + java.util.UUID.randomUUID();
        jdbc.update("""
                INSERT INTO den.den_managed_resource(id,organization_id,resource_type,resource_key,name,payload_json)
                VALUES (?,?,'prompt','legacy-prompt','旧提示词','{"visibility":"all_members","content":"旧正文"}')
                """,id,sample.org());
        assertThat(snapshot(employee).toString()).doesNotContain(id,"旧正文");
        mvc.perform(get(root + "/" + id).header("Authorization","Bearer " + admin))
                .andExpect(jsonPath("$.data.legacyState").value("pending_review"))
                .andExpect(jsonPath("$.data.payload").doesNotExist());
        var request = Map.<String,Object>of("id",id,"resourceType","prompt","expectedRevision","1","action","enable");
        assertThat(submit("/upsert",request).path("ok").asBoolean()).isFalse();
        var result = submit("/preview",Map.of("mode","template","payload",template().get("payload"),
                "values",Map.of("城市","城市 A")));
        assertThat(result.at("/data/renderedContent").asText()).isEqualTo("核对城市 A的住宿费用");
        assertThat(submit("/preview",Map.of("mode","skillImport","rawMarkdown",
                "---\nname: 核对\ndescription: 检查差旅\n---\n1. 检查发票")).at("/data/valid").asBoolean()).isTrue();
    }
}
