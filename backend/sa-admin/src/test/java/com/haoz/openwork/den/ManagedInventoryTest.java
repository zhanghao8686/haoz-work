package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    /** 分块启停只在真正变化时推进一次，重新索引与删除也必须通知客户端。 */
    @Test
    void tracksPublishedDocumentChanges() throws Exception {
        String org = sample.org();
        long kb = sample.library();
        long chunk = Long.parseLong(documents.listDocumentChunks(org, kb, sample.document()).get(0).get("id").toString());
        String first = revision();
        documents.updateChunk(org, kb, chunk, Map.of("enabled", false), "admin:1");
        String disabled = revision();
        assertThat(disabled).isNotEqualTo(first);
        documents.updateChunk(org, kb, chunk, Map.of("enabled", false), "admin:1");
        assertThat(revision()).isEqualTo(disabled);
        documents.updateChunk(org, kb, chunk, Map.of("enabled", true), "admin:1");
        String restored = revision();
        assertThat(restored).isNotEqualTo(disabled);
        documents.reindexKb(org, kb, "admin:1");
        String rebuilt = revision();
        assertThat(rebuilt).isNotEqualTo(restored);
        documents.deleteDocument(org, kb, sample.document(), "admin:1", "负责人");
        assertThat(revision()).isNotEqualTo(rebuilt);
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

    /** 生成跨端契约测试所需的合成快照，不包含登录令牌或原件内容。 */
    @Test
    void verifiesInventoryIdentityAgainstCurrentOrganization() throws Exception {
        var actual = snapshot(bearer);
        var organization = json.readTree(mvc.perform(get("/v1/org").header("Authorization", bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(organization.at("/currentMember/id").asText()).isEqualTo(actual.path("orgMemberId").asText());
        assertThat(organization.at("/currentMember/userId").asText()).isEqualTo(sample.employee());
        String output = System.getenv("OPENWORK_TEST_SNAPSHOT");
        if (output != null && !output.isBlank()) {
            json.writeValue(new java.io.File(output), Map.of("snapshot", actual, "organization", organization));
        }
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

    /** 同一员工两个登录终端独立确认，失败、离线、版本过期不能误报已应用。 */
    @Test
    void receiptsFollowCurrentSessionsAndAccess() throws Exception {
        jdbc.update("""
                INSERT INTO smart_admin.t_role_menu(role_id,menu_id)
                SELECT 1,m.menu_id FROM smart_admin.t_menu m WHERE m.api_perms='openwork:org:query'
                AND NOT EXISTS (SELECT FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=m.menu_id)
                """);
        sample.sessions().forEach(id -> jdbc.update("UPDATE den.den_client_session SET revoked_at=now() WHERE id=?", id));
        String raw = auth.issueSession(sample.employee(), sample.org(), "desktop");
        String second = "Bearer " + raw;
        String secondId = auth.resolve(raw, sample.org()).orElseThrow().getSessionId();
        String admin = "Bearer " + StpUtil.createLoginSession("1:1");
        String rev = revision();
        var success = Map.of("revision", rev, "state", "applied", "clientVersion", "0.0.0-dev");
        var failure = Map.of("revision", rev, "state", "failed", "reasonCode", "apply_failed", "clientVersion", "1.2.3");
        var initial = access(admin, sample.employee());
        assertThat(initial.path("targetSessions").asInt()).isEqualTo(2);
        assertThat(initial.at("/items/0/state").asText()).isEqualTo("pending");
        var first = ack(bearer, success, 200);
        assertThat(ack(bearer, success, 200)).isEqualTo(first);
        assertThat(ack(bearer, failure, 200)).isEqualTo(first);
        ack(second, failure, 200);
        var partial = access(admin, sample.employee());
        assertThat(partial.at("/items/0/state").asText()).isEqualTo("failed");
        assertThat(partial.path("appliedMembers").asInt()).isZero();
        assertThat(partial.path("appliedSessions").asInt()).isOne();
        assertThat(partial.toString()).doesNotContain(secondId, raw);
        ack(second, Map.of("revision", rev, "state", "incompatible", "reasonCode", "unsupported_contract",
                "clientVersion", "0.1.0"), 200);
        assertThat(access(admin, sample.employee()).at("/items/0/state").asText()).isEqualTo("incompatible");
        ack(second, success, 200);
        assertThat(access(admin, sample.employee()).path("appliedMembers").asInt()).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM den.den_resource_receipt WHERE organization_id=?",
                Integer.class, sample.org())).isEqualTo(2);
        jdbc.update("UPDATE den.den_client_session SET last_seen_at=now()-interval '1 day' WHERE id=?", secondId);
        assertThat(access(admin, sample.employee()).at("/items/0/state").asText()).isEqualTo("offline");
        var all = access(admin, null);
        assertThat(all.path("total").asInt()).isEqualTo(5);
        assertThat(all.path("items").size()).isOne();
        assertThat(all.path("targetMembers").asInt()).isOne();
        assertThat(access(admin, sample.other()).at("/items/0/state").asText()).isEqualTo("not_logged_in");
        jdbc.update("DELETE FROM knowledge.kb_access WHERE kb_id=?", sample.library());
        ack(bearer, success, 409);
        var denied = access(admin, sample.employee());
        assertThat(denied.at("/items/0/authorized").asBoolean()).isFalse();
        assertThat(denied.path("targetMembers").asInt()).isZero();
        assertThat(denied.at("/items/0/terminals/0/confirmed").asBoolean()).isFalse();
        auth.issueSession(sample.employee(), sample.org(), "desktop");
        assertThat(access(admin, sample.employee()).at("/items/0/terminals").size()).isEqualTo(3);
    }

    /** 不接受替他人确认、透传异常正文、无效版本或旧协议。 */
    @Test
    void rejectsUntrustedAcknowledgements() throws Exception {
        String rev = revision();
        ack(bearer, Map.of("revision", rev, "state", "applied", "clientVersion", "1.0.0",
                "clientSessionId", sample.sessions().get(0)), 400);
        ack(bearer, Map.of("revision", rev, "state", "applied", "clientVersion", "bogus"), 400);
        ack(bearer, Map.of("revision", rev, "state", "failed", "reasonCode", "synthetic-private", "clientVersion", "1.0.0"), 400);
        mvc.perform(post("/v1/resources/ack").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM den.den_resource_receipt WHERE organization_id=?",
                Integer.class, sample.org())).isZero();
    }

    /** 通过正式接口模拟终端，仅上报当前版本和结果。 */
    private JsonNode ack(String token, Map<String, String> body, int expected) throws Exception {
        return json.readTree(mvc.perform(post("/v1/resources/ack").header("Authorization", token)
                        .header("X-Work-Contract", "managed-v1").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body))).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsByteArray());
    }

    /** 分页查询管理端，检查人数不依赖当前页大小。 */
    private JsonNode access(String admin, String userId) throws Exception {
        var request = get("/admin/openwork/den/org/{id}/resources/effective-access", sample.org())
                .param("kind", "kb").param("id", "" + sample.library()).param("pageNum", "1").param("pageSize", "1")
                .header("Authorization", admin);
        if (userId != null) {
            request.param("userId", userId);
        }
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true))
                .andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
