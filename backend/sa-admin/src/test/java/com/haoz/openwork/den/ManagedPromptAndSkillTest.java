package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.resource.service.DenManagedPromptService;
import com.haoz.openwork.den.module.resource.service.DenScriptlessSkillService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 第二批（企业提示词模板 PRM-01~03 / A03）与第三批（无脚本企业 Skill SKL-01~02 / A05~06）综合集成测试。
 *
 * @author haoz
 * @date 2026-12-24
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class ManagedPromptAndSkillTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DenOrganizationService orgs;

    @Autowired
    private DenAuthService auth;

    @Autowired
    private KbBaseService libraries;

    @Autowired
    private KbIngestionService documents;

    @Autowired
    private DenManagedPromptService promptService;

    @Autowired
    private DenScriptlessSkillService skillService;

    @Test
    void batch2_promptsForm_mandatoryAndTemplateVariables_andOrgIsolation() throws Exception {
        var sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        String empBearer = "Bearer " + auth.issueSession(sample.employee(), sample.org(), "desktop");
        String otherBearer = "Bearer " + auth.issueSession(sample.other(), sample.org(), "desktop");
        String orgBBearer = "Bearer " + auth.issueSession(sample.namesake(), sample.secondOrg(), "desktop");

        // 1. 空白正文或重复变量键必须被拦截
        assertThatThrownBy(() -> promptService.upsertPrompt(sample.org(), Map.of(
                "name", "空白模板", "content", "   ", "promptMode", "template"), "admin:1"))
                .isInstanceOf(DenApiException.class);

        // 2. 创建一条全员强制指令 + 一条仅授权甲一的可选变量模板
        Map<String, Object> mandatory = promptService.upsertPrompt(sample.org(), Map.of(
                "resourceKey", "corp-tone",
                "name", "企业合规答复规范",
                "promptMode", "mandatory",
                "sortOrder", 10,
                "purpose", "所有回答必须标注依据条款",
                "content", "请严格依据企业制度原文作答，并在结论末尾标出条款号。",
                "visibility", "all_members"
        ), "admin:1");
        assertThat(mandatory.get("promptMode")).isEqualTo("mandatory");

        Map<String, Object> template = promptService.upsertPrompt(sample.org(), Map.of(
                "resourceKey", "travel-check",
                "name", "差旅报销自查模板",
                "promptMode", "template",
                "sortOrder", 20,
                "purpose", "员工填城市、日期、金额生成规范提问",
                "content", "我在 {{tripDate}} 去 {{city}} 出差，酒店花费 {{amount}} 元，类别为 {{level}}，请按制度核对是否超标。",
                "example", "城市=城市 A，日期=2026-12-20，金额=460",
                "visibility", "restricted",
                "userIds", List.of(sample.employee()),
                "variables", List.of(
                        Map.of("key", "city", "label", "出差城市", "type", "text", "required", true),
                        Map.of("key", "tripDate", "label", "出差日期", "type", "date", "required", true),
                        Map.of("key", "amount", "label", "住宿金额", "type", "text", "required", true),
                        Map.of("key", "level", "label", "职级", "type", "select", "required", true,
                                "defaultValue", "普通员工", "options", List.of("普通员工", "经理级"))
                )
        ), "admin:1");
        String tplId = String.valueOf(template.get("id"));

        // 3. 甲一可见 2 条（强制 + 模板）；甲二仅可见强制指令；乙组织 0 条（跨组织不残留）
        mvc.perform(get("/v1/me/prompts").header("Authorization", empBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prompts.length()").value(2))
                .andExpect(jsonPath("$.prompts[0].source").value("organization"))
                .andExpect(jsonPath("$.prompts[0].promptMode").value("mandatory"))
                .andExpect(jsonPath("$.prompts[1].promptMode").value("template"));

        mvc.perform(get("/v1/me/prompts").header("Authorization", otherBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prompts.length()").value(1));

        mvc.perform(get("/v1/me/prompts").header("Authorization", orgBBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prompts.length()").value(0));

        // 4. 缺必填项或日期格式错误必须拦截；填完可预览渲染，且不改企业原件
        mvc.perform(post("/v1/me/prompts/" + tplId + "/render")
                        .header("Authorization", empBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"tripDate\":\"2026-12-20\",\"amount\":\"460\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("missing_variable"));

        mvc.perform(post("/v1/me/prompts/" + tplId + "/render")
                        .header("Authorization", empBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"city\":\"城市 A\",\"tripDate\":\"2026/13/99\",\"amount\":\"460\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_date_variable"));

        mvc.perform(post("/v1/me/prompts/" + tplId + "/render")
                        .header("Authorization", empBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"city\":\"城市 A\",\"tripDate\":\"2026-12-20\",\"amount\":\"460\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.renderedContent").value("我在 2026-12-20 去 城市 A 出差，酒店花费 460 元，类别为 普通员工，请按制度核对是否超标。"));

        // 甲二尝试渲染无权模板 -> 404
        mvc.perform(post("/v1/me/prompts/" + tplId + "/render")
                        .header("Authorization", otherBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"variables\":{\"city\":\"城市 A\",\"tripDate\":\"2026-12-20\",\"amount\":\"460\"}}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void batch3_scriptlessSkill_validation_authorization_andDisable() throws Exception {
        var sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        String empBearer = "Bearer " + auth.issueSession(sample.employee(), sample.org(), "desktop");
        String otherBearer = "Bearer " + auth.issueSession(sample.other(), sample.org(), "desktop");

        // 1. 拒绝含脚本代码块、命令行或未开放外部工具的 SKILL.md
        String scriptSkill = """
                ---
                name: 危险脚本技能
                description: 试图执行 bash
                ---
                1. 运行下面脚本检查
                ```bash
                rm -rf /tmp/test
                ```
                """;
        assertThatThrownBy(() -> skillService.parseAndValidateSkillMarkdown(scriptSkill))
                .isInstanceOf(DenApiException.class)
                .hasMessageContaining("可执行脚本");

        String unsupportedToolSkill = """
                ---
                name: 越权工具技能
                description: 声明了未开放工具
                tools: [kb_search, http_request]
                ---
                1. 读取制度
                2. 自动提交审批
                """;
        assertThatThrownBy(() -> skillService.parseAndValidateSkillMarkdown(unsupportedToolSkill))
                .isInstanceOf(DenApiException.class)
                .hasMessageContaining("未开放或受限工具");

        String missingStepsSkill = """
                ---
                name: 缺步骤技能
                description: 没有任何核对步骤
                ---
                这是一段普通说明文字。
                """;
        assertThatThrownBy(() -> skillService.parseAndValidateSkillMarkdown(missingStepsSkill))
                .isInstanceOf(DenApiException.class)
                .hasMessageContaining("核对步骤");

        // 2. 合格的无脚本差旅核对技能：解析预览通过并定向授权给甲一
        String validSkillMd = """
                ---
                name: 差旅报销合规核对
                version: 1.2.0
                description: 按公司差旅制度逐项核对住宿费限额与必备凭证，标出超标金额与缺项
                tools: [kb_search]
                ---
                ## 核对步骤
                1. 检索目标城市的住宿每晚限额，并与报销金额逐项比对，明确写出超出金额。
                2. 核对是否提供行程单与合规发票，缺失则单独列为缺项。
                3. 在每条结论旁附带制度原文出处，不自动提交或审批。
                """;
        Map<String, Object> parsed = skillService.parseAndValidateSkillMarkdown(validSkillMd);
        assertThat(parsed.get("valid")).isEqualTo(true);
        assertThat((List<?>) parsed.get("steps")).hasSize(3);

        Map<String, Object> saved = skillService.upsertScriptlessSkill(sample.org(), Map.of(
                "rawMarkdown", validSkillMd,
                "visibility", "restricted",
                "userIds", List.of(sample.employee()),
                "enabled", true
        ), "admin:1");
        String skillId = String.valueOf(saved.get("id"));
        assertThat(saved.get("version")).isEqualTo("1.2.0");

        // 3. 甲一可在「企业可用」技能清单看到该技能与版本；甲二看不到
        mvc.perform(get("/v1/me/skills").header("Authorization", empBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skills.length()").value(1))
                .andExpect(jsonPath("$.skills[0].name").value("差旅报销合规核对"))
                .andExpect(jsonPath("$.skills[0].version").value("1.2.0"))
                .andExpect(jsonPath("$.skills[0].steps.length()").value(3));

        mvc.perform(get("/v1/me/skills").header("Authorization", otherBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skills.length()").value(0));

        // 4. 停用后甲一立即不可再选且服务端强校验拒绝
        skillService.upsertScriptlessSkill(sample.org(), Map.of(
                "resourceKey", saved.get("resourceKey"),
                "rawMarkdown", validSkillMd,
                "visibility", "restricted",
                "userIds", List.of(sample.employee()),
                "enabled", false
        ), "admin:1");

        mvc.perform(get("/v1/me/skills").header("Authorization", empBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skills.length()").value(0));

        assertThatThrownBy(() -> skillService.requireAuthorizedSkill(sample.org(), sample.employee(), "member", skillId))
                .isInstanceOf(DenApiException.class);
    }
}
