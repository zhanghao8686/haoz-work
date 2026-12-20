package com.haoz.openwork.den;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.auth.service.DenAuthService;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbIngestionService;
import com.haoz.openwork.den.module.org.service.DenOrganizationService;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证管理端预览、保存、失权及写入失败的原子性。
 *
 * @author haoz
 * @date 2026-12-20
 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
class KbAccessChangeTest {
    @Autowired private DenOrganizationService orgs;
    @Autowired private DenAuthService auth;
    @Autowired private KbBaseService libraries;
    @Autowired private KbIngestionService documents;
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @SpyBean private DenAuditLogService audit;
    private ManagedKnowledgeFixture sample;
    private String root;
    private String token;
    private long revision;

    /** 使用数据库当下的版本，避免假设文档入库不修改版本。 */
    @BeforeEach
    void setup() {
        sample = ManagedKnowledgeFixture.create(orgs, auth, libraries, documents);
        root = "/admin/openwork/den/org/" + sample.org();
        token = "Bearer " + StpUtil.createLoginSession("1:1");
        revision = currentRevision();
    }

    /** 从独立查询读取实际修订号。 */
    private long currentRevision() {
        return jdbc.queryForObject("SELECT revision FROM knowledge.kb_base WHERE id=?", Long.class, sample.library());
    }

    /** 页面依据实际角色权限裁剪操作，不用超级管理员标志猜测目录和内容资格。 */
    @Test
    @Transactional
    void knowledgeContextDistinguishesActualGrants() throws Exception {
        String path = "/admin/openwork/den/kbs/context";
        jdbc.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN "
                + "(SELECT menu_id FROM smart_admin.t_menu WHERE api_perms='openwork:org:query')");
        mvc.perform(get(path).header("Authorization", token))
                .andExpect(jsonPath("$.data.organizations[*].id").isNotEmpty())
                .andExpect(jsonPath("$.data.manage").value(true))
                .andExpect(jsonPath("$.data.directory").value(false));
        jdbc.update("INSERT INTO smart_admin.t_role_menu(role_id,menu_id) "
                + "SELECT 1,menu_id FROM smart_admin.t_menu WHERE api_perms='openwork:org:query'");
        mvc.perform(get(path).header("Authorization", token)).andExpect(jsonPath("$.data.directory").value(true));
        jdbc.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=9931");
        mvc.perform(get(path).header("Authorization", token)).andExpect(jsonPath("$.data.manage").value(false))
                .andExpect(jsonPath("$.data.directory").value(false));
        mvc.perform(get(root + "/kbs").header("Authorization", token))
                .andExpect(jsonPath("$.data[*].userIds").isEmpty());
    }

    /** 预览不写，删除个人授权后仍有角色来源，再撤至无人，归档恢复不得扩权。 */
    @Test
    @Transactional
    void previewSaveAndRestore() throws Exception {
        String path = root + "/kbs/" + sample.library();
        jdbc.update("""
                INSERT INTO smart_admin.t_role_menu(role_id,menu_id)
                SELECT 1,m.menu_id FROM smart_admin.t_menu m WHERE m.api_perms='openwork:org:query'
                AND NOT EXISTS (SELECT FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=m.menu_id)
                """);
        mvc.perform(post(root + "/kbs").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"未分配\"}")).andExpect(jsonPath("$.data.visibility").value("restricted"))
                .andExpect(jsonPath("$.data.revision").value("1")).andExpect(jsonPath("$.data.userIds").isEmpty());
        var dual = Map.of("mode", "access", "kind", "kb", "id", sample.library(), "expectedRevision", revision,
                "visibility", "restricted", "roles", List.of("member"), "userIds", List.of(sample.employee()));
        mvc.perform(post(root + "/resources/preview").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(dual)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.added").value(2));
        assertThat(currentRevision()).isEqualTo(revision);
        mvc.perform(put(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(dual))).andExpect(jsonPath("$.data.revision").value("" + (revision + 1)));
        mvc.perform(post(path + "/update").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(dual))).andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.code").value(30901));
        var roleOnly = Map.of("mode", "access", "kind", "kb", "id", sample.library(), "expectedRevision", revision + 1,
                "visibility", "restricted", "roles", List.of("member"), "userIds", List.of());
        mvc.perform(post(root + "/resources/preview").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(roleOnly)))
                .andExpect(jsonPath("$.data.removed").value(0)).andExpect(jsonPath("$.data.retainedByOtherSource").value(1));
        mvc.perform(post(path + "/update").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(roleOnly))).andExpect(jsonPath("$.data.userIds").isEmpty());
        Long aclId = jdbc.queryForObject("SELECT id FROM knowledge.kb_access WHERE kb_id=?", Long.class, sample.library());
        change(Map.of("expectedRevision", revision + 2, "roles", List.of("member"), "userIds", List.of()));
        assertThat(currentRevision()).isEqualTo(revision + 2);
        assertThat(jdbc.queryForObject("SELECT id FROM knowledge.kb_access WHERE kb_id=?", Long.class, sample.library()))
                .isEqualTo(aclId);
        change(Map.of("expectedRevision", revision + 2, "roles", List.of(), "userIds", List.of()));
        change(Map.of("expectedRevision", revision + 3, "status", "archived"));
        change(Map.of("expectedRevision", revision + 4, "status", "active"));
        assertThat(currentRevision()).isEqualTo(revision + 5);
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", null, false)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM den.den_audit_log WHERE target_type='knowledge_base' "
                + "AND target_id=? AND action='kb.update'", Integer.class, "" + sample.library())).isEqualTo(5);
    }

    /** 有管理权但无目录权不能查询人员，也不能通过猜 ID 预览差异。 */
    @Test
    @Transactional
    void withoutDirectoryPermission() throws Exception {
        jdbc.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN "
                + "(SELECT menu_id FROM smart_admin.t_menu WHERE api_perms='openwork:org:query')");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(root + "/kbs")
                        .header("Authorization", token)).andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data[*].userIds").isEmpty()).andExpect(jsonPath("$.data[*].memberIds").isEmpty());
        var payload = Map.of("mode", "access", "kind", "kb", "id", sample.library(),
                "expectedRevision", revision, "userIds", List.of(sample.other()));
        for (String path : List.of("/resources/preview", "/kbs/" + sample.library() + "/update")) {
            mvc.perform(post(root + path).header("Authorization", token)
                            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload)))
                    .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.data").doesNotExist());
        }
        mvc.perform(post(root + "/kbs/" + sample.library() + "/delete").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(jsonPath("$.ok").value(false));
        assertThat(currentRevision()).isEqualTo(revision);
    }

    /** 缺修订、旧字段歧义、同名异组织及成员记录号一律拒绝。 */
    @Test
    void rejectsUntrustedSubjectsAndStaleUpdates() {
        assertThatThrownBy(() -> change(Map.of("status", "archived"))).isInstanceOf(DenApiException.class);
        for (var id : List.of(sample.namesake(), orgs.requireActiveMembership(sample.org(), sample.employee()).getId())) {
            assertThatThrownBy(() -> change(Map.of("expectedRevision", revision, "memberIds", List.of(id))))
                    .isInstanceOf(DenApiException.class);
        }
        assertThatThrownBy(() -> change(Map.of("expectedRevision", revision, "memberIds", List.of(sample.employee()),
                "userIds", List.of(sample.other())))).isInstanceOf(DenApiException.class);
        assertThat(currentRevision()).isEqualTo(revision);
    }

    /** 两个独立事务使用同一个版本，只能一项成功。 */
    @Test
    void onlyOneWriterWins() throws Exception {
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> saveAfter(barrier, sample.other()));
            var second = pool.submit(() -> saveAfter(barrier, sample.admin()));
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(currentRevision()).isEqualTo(revision + 1);
        } finally {
            pool.shutdownNow();
        }
    }

    /** 并发提交后返回真实业务状态。 */
    private int saveAfter(CyclicBarrier barrier, String user) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            change(Map.of("expectedRevision", revision, "userIds", List.of(user)));
            return 200;
        } catch (DenApiException ex) {
            return ex.getHttpStatus();
        }
    }

    /** 只在最后写审计时注入失败，在事务外验证权限和版本一起回滚。 */
    @Test
    void auditFailureRollsBack() {
        doThrow(new IllegalStateException("模拟审计不可写")).when(audit).record(eq(sample.org()), anyString(),
                eq("kb.update"), anyString(), anyString(), anyMap());
        assertThatThrownBy(() -> change(Map.of("expectedRevision", revision, "memberIds", List.of(sample.other()))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(currentRevision()).isEqualTo(revision);
        assertThat(libraries.resolveAuthorizedKbIds(sample.org(), sample.employee(), "member", null, false))
                .containsExactly(sample.library());
    }

    /** 调用和后台相同的事务服务。 */
    private void change(Map<String, Object> body) {
        libraries.updateKb(sample.org(), sample.library(), body, "admin:1", "测试");
    }
}
