package com.haoz.openwork.den;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import com.haoz.openwork.den.module.policy.service.DenDesktopPolicyService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 通过两次真实 HTTP 序列化检查按人修订，旧摘要不能充当授权。
 *
 * @author haoz
 * @date 2026-12-20
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class ManagedInventoryTest {
    @Autowired private DenOrganizationService orgs;
    @Autowired private DenAuthService auth;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private DenDesktopPolicyService policies;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private ManagedKnowledgeFixture sample;
    private String bearer;

    /** 仅为本样例启用知识能力。 */
    @BeforeEach
    void setup() {
        sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        bearer = "Bearer " + auth.issueSession(sample.employee(), sample.org(), "desktop");
        jdbc.update("UPDATE den.den_organization SET feature_flags_json = "
                + "'{\"managedWork\":{\"knowledgeChat\":true}}'::jsonb WHERE id=?", sample.org());
    }

    /** 取正式响应，不能直接把内部实体当作端侧清单。 */
    private JsonNode snapshot(String token) throws Exception {
        return json.readTree(mvc.perform(get("/v1/resources").header("Authorization", token)
                        .header("X-Work-Contract", "managed-v1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.contract").value("managed-v1")).andExpect(jsonPath("$.resources.llmProviders").isMap())
                .andExpect(jsonPath("$.resources.marketplaces").isMap()).andExpect(jsonPath("$.items").isEmpty())
                .andReturn().getResponse().getContentAsByteArray());
    }

    /** 读取原增量探测接口。 */
    private String revision() throws Exception {
        return json.readTree(mvc.perform(get("/v1/org/inventory-revision").header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray()).path("revision").asText();
    }

    /** 改顺序不触发同步；数量不变但修订、来源、角色或策略变化必须触发。 */
    @Test
    void detectsChangesWithoutCounting() throws Exception {
        String first = revision();
        var snapshot = snapshot(bearer);
        assertThat(first).startsWith("inv_").isEqualTo(snapshot.path("revision").asText());
        var items = snapshot.at("/resources/knowledgeBases");
        assertThat(items.size()).isOne();
        assertThat(items.get(0).path("id").asText()).isEqualTo("" + sample.library());
        assertThat(snapshot.toString()).doesNotContain("payload", "\"sources\"", "userIds", "roles", "专用库",
                sample.employee(), sample.other(), "400 元", "差旅报销管理办法");
        jdbc.update("UPDATE knowledge.kb_base SET revision=revision+1 WHERE id=?", sample.library());
        String changed = revision();
        assertThat(changed).isNotEqualTo(first);
        jdbc.update("INSERT INTO knowledge.kb_access(organization_id,kb_id,subject_type,subject_id) VALUES (?,?,'role','member')",
                sample.org(), sample.library());
        String source = revision();
        assertThat(source).isNotEqualTo(changed);
        orgs.updateMemberRole(sample.org(), sample.employee(), "admin");
        String role = revision();
        assertThat(role).isNotEqualTo(source);
        policies.publishPolicy(sample.org(), true, false, Map.of(), "test");
        assertThat(revision()).isNotEqualTo(role);
        libraries.createKb(sample.org(), Map.of("name", "第二份", "visibility", "all_members"), "admin:1", "测试");
        var before = snapshot(bearer);
        jdbc.update("UPDATE knowledge.kb_base SET update_time=now()+interval '1 hour' WHERE id=?", sample.library());
        var after = snapshot(bearer);
        assertThat(before.at("/resources/knowledgeBases").size()).isEqualTo(2);
        assertThat(after).isEqualTo(before);
    }

    /** 探测与下载之间撤权，后一次只返回新摘要和合法空集。 */
    @Test
    void revocationBetweenRequestsIsAuthoritative() throws Exception {
        String first = revision();
        jdbc.update("DELETE FROM knowledge.kb_access WHERE kb_id=?", sample.library());
        var after = snapshot(bearer);
        assertThat(after.path("revision").asText()).isNotEqualTo(first).isEqualTo(revision());
        assertThat(after.at("/resources/knowledgeBases").isArray()).isTrue();
        assertThat(after.at("/resources/knowledgeBases").size()).isZero();
        String other = "Bearer " + auth.issueSession(sample.other(), sample.org(), "desktop");
        assertThat(snapshot(other).path("revision")).isNotEqualTo(after.path("revision"));
        mvc.perform(get("/v1/resources").header("Authorization", bearer))
                .andExpect(jsonPath("$.resources.knowledgeBases").doesNotExist()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/v1/resources").header("Authorization", bearer).header("X-Work-Contract", "unknown"))
                .andExpect(status().isConflict());
    }
}
