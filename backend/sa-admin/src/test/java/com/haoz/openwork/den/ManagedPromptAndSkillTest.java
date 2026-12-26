package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenWorkResourceFacade;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.resource.service.DenManagedPromptService;
import com.haoz.openwork.den.module.resource.service.DenScriptlessSkillService;
import com.haoz.openwork.den.module.resource.service.WorkResourceManagementService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 第二、三批只通过受管资源入口发布，组织和登录态由真实业务服务产生。 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class ManagedPromptAndSkillTest {
    @Autowired private MockMvc mvc;
    @Autowired private DenOrganizationService orgs;
    @Autowired private DenAuthService auth;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private DenManagedPromptService prompts;
    @Autowired private DenScriptlessSkillService skills;
    @Autowired private WorkResourceManagementService management;
    @Autowired private DenWorkResourceFacade work;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;

    /** 结构和类型严格匹配，填入的变量内容不再被当作下一条占位符。 */
    @Test
    void validateAndRenderOnlyOnce() {
        var input = Map.<String,Object>of("schemaVersion",1,"kind","template","description","生成规范提问",
                "content","{{城市}} {{日期}} {{级别}} {{城市}}",
                "variables",List.of(Map.of("key","城市","type","text","required",true),
                        Map.of("key","日期","type","date","required",true),
                        Map.of("key","级别","type","select","options",List.of("甲","乙"),"defaultValue","甲")));
        var template = prompts.normalize(input);
        assertThat(prompts.render(template, Map.of("城市","{{日期}}","日期","2024-02-29")))
                .isEqualTo("{{日期}} 2024-02-29 甲 {{日期}}");
        for (var bad : List.<Map<String,Object>>of(Map.of("城市","A","日期","2025-02-29"),
                Map.of("日期","2026-12-20"),Map.of("城市","A","日期","2026-12-20","级别","未知"),
                Map.of("城市","A","日期","2026-12-20","extra","x"),Map.of("城市","A".repeat(2001),"日期","2026-12-20"))) {
            assertThatThrownBy(() -> prompts.render(template,bad)).isInstanceOf(DenApiException.class);
        }
        for (String bad : List.of("","{{城市.属性}}","{{日期}}","{{a+b}}","{{城市}}".repeat(2000))) {
            var changed = new java.util.HashMap<>(input);
            changed.put("content",bad);
            assertThatThrownBy(() -> prompts.normalize(changed)).isInstanceOf(DenApiException.class);
        }
    }

    /** 默认关闭且不继承其他租户的指令，单人和角色重叠只送一次。 */
    @Test
    void mandatoryInstructionsStaySeparate() throws Exception {
        var f = fixture();
        var restricted = Map.of("mode","restricted","roles",List.of("member"),"userIds",List.of(f.employee()));
        for (int i : List.of(10,5)) {
            var access = i==5 ? Map.of("mode","all_members","roles",List.of(),"userIds",List.of()) : restricted;
            management.save(f.org(),Map.of("resourceKey","tone"+i,"name","指令"+i,"resourceType","prompt",
                    "version","1","enabled",true,"expectedRevision","0","access",access,"payload",
                    Map.of("schemaVersion",1,"kind","instruction","description","保持文风","content","规则"+i,"priority",i)),
                    true,"admin:1");
        }
        assertThat(work.instructions(f.org(),f.employee())).extracting(p -> p.get("content")).containsExactly("规则5","规则10");
        assertThat(work.instructions(f.secondOrg(),f.namesake())).isEmpty();
        String token = "Bearer " + auth.issueSession(f.employee(),f.org(),"desktop");
        mvc.perform(get("/v1/me/prompts").header("Authorization",token)).andExpect(jsonPath("$.prompts").isEmpty());
        mvc.perform(get("/v1/me/prompts").header("Authorization",token).header("X-Work-Contract","managed-v1"))
                .andExpect(jsonPath("$.prompts.length()").value(2))
                .andExpect(jsonPath("$.prompts[0].source").value("organization"))
                .andExpect(jsonPath("$.prompts[1].source").value("member"))
                .andExpect(jsonPath("$.prompts[1].content").value("规则10"))
                .andExpect(jsonPath("$.prompts[1].payload").doesNotExist());
        jdbc.update("UPDATE den.den_organization SET feature_flags_json='{\"managedWork\":{\"knowledgeChat\":true}}' WHERE id=?",f.org());
        assertThatThrownBy(() -> work.instructions(f.org(),f.employee())).isInstanceOf(DenApiException.class);
    }

    /** 逐一验证脚本、依赖、重复键、别名、显式标签及文件大小边界。 */
    @Test
    void rejectsUnsafeSkillDocuments() {
        String header = "---\nname: 核对\ndescription: 核对材料\n";
        for (var extra : List.of("tools: [http_request]","name: 重复名称","run: echo","other: 1",
                "tools: &a [kb_search]","version: !!str v1","tools: null","tools: [null]")) {
            assertThatThrownBy(() -> skills.parseAndValidateSkillMarkdown(header+extra+"\n---\n1. 核实票据"))
                    .isInstanceOf(DenApiException.class);
        }
        for (var body : List.of("无步骤","1. 读取 ../说明.md","1. curl http://example.test",
                "1. scripts/run.sh","1. \u0060\u0060\u0060bash\n执行","1. "+"大".repeat(22000))) {
            assertThatThrownBy(() -> skills.parseAndValidateSkillMarkdown(header+"---\n"+body))
                    .isInstanceOf(DenApiException.class);
        }
    }

    /** 标题、说明和禁止调用工具的文字可以保留，只有列表项用于核对。 */
    @Test
    void acceptsPlainSkillWithSafetyNotes() {
        String raw = """
                ---
                name: 差旅核对
                description: 仅作核对，不调用外部工具
                tools: [kb_search]
                ---
                # 出差说明
                请不要调用工具，禁止执行脚本。请勿读取外部文件。
                不依赖外部工具。Do not use external tools. 不要调用 sample_tool。
                可调用 kb_search 核验授权范围内的制度。

                1. 按 2026/12/26 的标准核实住宿费（元/晚）。
                - 检查发票和行程单。
                """;
        assertThat(skills.parseAndValidateSkillMarkdown(raw)).containsEntry("steps",
                List.of("按 2026/12/26 的标准核实住宿费（元/晚）。","检查发票和行程单。"));
    }

    /** 仅使用合成文本，检查步骤、说明段、依赖声明和解码后的元数据。 */
    @Test
    void rejectsSkillDependenciesInAllTextFields() {
        String header = "---\nname: 核对\ndescription: 核对资料\n---\n";
        for (var body : List.of("1. 必须调用外部工具生成说明", "1. 请读取 附件/说明.md",
                "1. 核对票据\n依赖：外部工具", "1. 核对票据\nrequires: [sample_tool]",
                "1. 核对票据\n# 必须执行脚本", "1. Use an external tool to check the form.",
                "1. 不要调用工具，但需要调用外部工具", "1. 读取 /资料/说明.txt", "1. 核对票据\n工具：示例助手",
                "1. 调用 sample_tool 核对", "1. Invoke sample_tool to check the form.")) {
            assertThatThrownBy(() -> skills.parseAndValidateSkillMarkdown(header + body))
                    .as(body).isInstanceOf(DenApiException.class).hasFieldOrPropertyWithValue("code", "invalid_skill");
        }
        String encoded = "---\nname: 核对\ndescription: \"读取 附件\\x2f说明.md\"\n---\n1. 核实票据";
        assertThatThrownBy(() -> skills.parseAndValidateSkillMarkdown(encoded)).isInstanceOf(DenApiException.class);
    }

    /** 直接调用保存服务也必须校验原文，不依赖浏览器已做过预览。 */
    @Test
    void cannotPublishSkillRequiringUnsupportedTools() {
        var f = fixture();
        String raw = "---\nname: 核对\ndescription: 核对资料\n---\n1. 核对票据\n依赖：外部工具";
        var form = Map.<String,Object>of("resourceKey","invalid-skill","resourceType","skill","name","核对",
                "version","1.0.0","enabled",true,"expectedRevision","0",
                "access",Map.of("mode","all_members","roles",List.of(),"userIds",List.of()),
                "payload",Map.of("schemaVersion",1,"kind","skill","rawMarkdown",raw));
        assertThatThrownBy(() -> management.save(f.org(),form,true,"admin:1"))
                .isInstanceOf(DenApiException.class).hasFieldOrPropertyWithValue("code","invalid_skill");
    }

    /** 技能只在有权时按版本加载，角色和个人权限相互独立。 */
    @Test
    void authorizesAndDisablesScriptlessSkill() throws Exception {
        var f = fixture();
        String raw = "---\nname: 差旅检查\nversion: 1.2.0\ndescription: 核对材料\ntools: [kb_search]\n---\n1. 核对住宿费用\n2. 检查行程单";
        var parsed = skills.parseAndValidateSkillMarkdown(raw);
        assertThat((List<?>)parsed.get("steps")).hasSize(2);
        var created = management.save(f.org(),Map.of("resourceKey","travel","resourceType","skill",
                "name","差旅检查","version","1.2.0","enabled",true,"expectedRevision","0",
                "payload",Map.of("schemaVersion",1,"kind","skill","rawMarkdown",raw,"example","核对一晚住宿"),
                "access",Map.of("mode","restricted","userIds",List.of(f.employee()),"roles",List.of())),true,"admin:1");
        String id = created.get("id").toString();
        var details = work.resolve(f.org(),f.employee(),id,"1");
        assertThat(details).containsEntry("version","1.2.0").containsEntry("steps",parsed.get("steps"));
        assertThat(json.writeValueAsString(details)).doesNotContain("userIds","rawMarkdown","roles","payload");
        assertThatThrownBy(() -> work.resolve(f.org(),f.other(),id,"1")).isInstanceOf(DenApiException.class);
        assertThatThrownBy(() -> work.resolve(f.org(),f.admin(),id,"1")).isInstanceOf(DenApiException.class);
        assertThatThrownBy(() -> work.resolve(f.org(),f.employee(),id,"0")).isInstanceOf(DenApiException.class);
        management.save(f.org(),Map.of("resourceType","skill","action","disable","id",id,"expectedRevision","1"),true,"admin:1");
        assertThat(work.authorized(f.org(),f.employee(),id,"skill")).isFalse();
        assertThatThrownBy(() -> work.resolve(f.org(),f.employee(),id,"1")).isInstanceOf(DenApiException.class);
    }

    /** 显式开通当前样例组织的两批资源。 */
    private ManagedKnowledgeFixture fixture() {
        var f = ManagedKnowledgeFixture.create(orgs,auth,libraries,documents);
        jdbc.update("""
                UPDATE den.den_organization SET feature_flags_json=
                '{"managedWork":{"knowledgeChat":true,"templates":true,"skills":true}}'::jsonb WHERE id=?
                """,f.org());
        return f;
    }
}
