package com.haoz.openwork.gateway;

import cn.dev33.satoken.stp.StpUtil;
import com.haoz.openwork.den.api.DenOrganizationFacade;
import net.lab1024.sa.admin.AdminApplication;
import net.lab1024.sa.admin.module.business.openwork.service.AdminUsageReviewService;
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

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 核对动作与查用量、提额审批分别鉴权；每条用例回滚角色和账本。 */
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Transactional
class GwUsageReconciliationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired DenOrganizationFacade orgs;
    @Autowired AdminUsageReviewService review;
    private String org, other, auth, root;
    private final String request = UUID.randomUUID().toString();
    private static final String PAID = """
            {"expectedState":"unknown","result":"charged","settlementRef":"BILL-12345",
             "settledCost":1.234567,"promptTokens":3,"completionTokens":2}
            """;

    /** 两组织和本轮两个尝试。 */
    @BeforeEach
    void setup() {
        org = createOrg();
        other = createOrg();
        auth = "Bearer " + StpUtil.createLoginSession("1:1");
        root = "/admin/openwork/gateway/org/" + org + "/usage";
        db.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id IN (9400,9402)");
        db.update("INSERT INTO smart_admin.t_role_menu(role_id,menu_id) VALUES (1,9400)");
        db.update("""
                INSERT INTO gateway.gw_usage_log(request_id,organization_id,user_id,provider_id,gateway_model_id,
                upstream_model_name,http_status,usage_purpose,turn_id,attempt_state,cost_state,reserved_tokens,reserved_cost)
                VALUES (?,?,'user','p','alias','model',0,'answer','turn','unknown','unmetered',100,2),
                       (?,?,'user','p','alias','model',200,'rerank','turn','settled','unpriced',50,0)
                """, request, org, UUID.randomUUID().toString(), org);
    }

    /** 生成有效测试组织。 */
    private String createOrg() {
        String name = UUID.randomUUID().toString().substring(0, 10);
        return orgs.createOrganization(name, name, 3, name + "@example.test", "测试", UUID.randomUUID().toString(), 1L).getId();
    }

    /** 不保留任何合成核对资格。 */
    @AfterEach
    void reset() { review.setReviewers(Set.of()); }

    /** 核对接口使用业务码，不以 HTTP 200 判断成功。 */
    private void submit(String path, String json, boolean ok) throws Exception {
        mvc.perform(post(path + "/" + request + "/reconcile").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(jsonPath("$.ok").value(ok));
    }

    /** 查询者、提额审批人、不同组织均不能改账；成功后重复提交只有一条审计。 */
    @Test
    void limitsReviewAndDeduplicatesReceipts() throws Exception {
        mvc.perform(get(root + "/summary").param("turnId", "turn").header("Authorization", auth))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andExpect(jsonPath("$.data.totalRequests").value(1))
                .andExpect(jsonPath("$.data.pendingAttempts").value(1))
                .andExpect(jsonPath("$.data.unverifiedCosts").value(1))
                .andExpect(jsonPath("$.data.canReconcile").value(false));
        review.setReviewers(Set.of(org + ":1"));
        submit(root, PAID, false);
        db.update("INSERT INTO smart_admin.t_role_menu(role_id,menu_id) VALUES (1,9402)");
        review.setReviewers(Set.of(other + ":1"));
        submit(root, PAID, false);
        submit(root.replace(org, other), PAID, false);
        review.setReviewers(Set.of(org + ":1"));
        mvc.perform(get(root + "/summary").param("requestId", request).param("attemptState","unknown")
                        .param("usagePurpose","answer").header("Authorization", auth))
                .andExpect(jsonPath("$.data.canReconcile").value(true))
                .andExpect(jsonPath("$.data.records.length()").value(1))
                .andExpect(jsonPath("$.data.records[0].reservedTokens").value(100))
                .andExpect(jsonPath("$.data.records[0].estimatedCost").doesNotExist());
        submit(root, PAID.replace("BILL-12345", "uncontrolled text"), false);
        submit(root, PAID.replace("1.234567", "1.2345678"), false);
        submit(root, PAID, true);
        submit(root, PAID, true);
        submit(root, PAID.replace("1.234567", "1.2"), false);
        mvc.perform(get(root + "/summary").param("requestId", request).header("Authorization", auth))
                .andExpect(jsonPath("$.data.records[0].settledCost").value(1.234567))
                .andExpect(jsonPath("$.data.records[0].costState").value("reconciled"))
                .andExpect(jsonPath("$.data.pendingAttempts").value(0))
                .andExpect(jsonPath("$.data.records[0].settlementRef").doesNotExist())
                .andExpect(jsonPath("$.data.totalTokens").value(5));
        assertThat(db.queryForObject("SELECT count(*) FROM den.den_audit_log WHERE organization_id=? AND target_id=? AND actor_id='admin:1'",
                Integer.class, org, request)).isOne();
        assertThat(db.queryForObject("SELECT count(*) FROM gateway.gw_usage_log WHERE organization_id=?", Integer.class, org)).isEqualTo(2);
        db.update("DELETE FROM smart_admin.t_role_menu WHERE role_id=1 AND menu_id=9400");
        mvc.perform(get(root + "/summary").header("Authorization", auth)).andExpect(jsonPath("$.ok").value(false));
    }

    /** 确认没有收费不能伪造用量，不能提前核对正在请求中的记录。 */
    @Test
    void onlyReleasesConfirmedFreeAttempt() throws Exception {
        db.update("INSERT INTO smart_admin.t_role_menu(role_id,menu_id) VALUES (1,9402)");
        review.setReviewers(Set.of(org + ":1"));
        String free = "{\"expectedState\":\"unknown\",\"result\":\"free\",\"settlementRef\":\"REF-555\"}";
        db.update("UPDATE gateway.gw_usage_log SET attempt_state='reserved' WHERE request_id=?", request);
        submit(root, free.replace("unknown","reserved"), false);
        db.update("UPDATE gateway.gw_usage_log SET attempt_state='unknown' WHERE request_id=?", request);
        submit(root, free, true);
        submit(root, free, true);
        mvc.perform(get(root + "/summary").param("attemptState","released").header("Authorization",auth))
                .andExpect(jsonPath("$.data.records[0].costState").value("confirmed_free"))
                .andExpect(jsonPath("$.data.records[0].promptTokens").doesNotExist())
                .andExpect(jsonPath("$.data.totalRequests").value(1));
    }
}
