package com.haoz.openwork.den;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.bi.service.BiGoldenSqlService;
import com.haoz.openwork.den.module.bi.service.BiQueryService;
import com.haoz.openwork.den.module.bi.service.BiSensitiveMasker;
import com.haoz.openwork.den.module.bi.service.BiSqlGuardrail;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V2.2 ChatBI 黄金 SQL 示例库与敏感列分级治理回归测试。
 *
 * @author haoz
 * @date 2026-12-16
 */
@SpringBootTest(classes = AdminApplication.class)
@Transactional
class BiGoldenSqlAndMaskingTest {

    @Autowired
    private BiQueryService biQueryService;

    @Autowired
    private BiGoldenSqlService goldenSqlService;

    @Autowired
    private BiSqlGuardrail sqlGuardrail;

    @Autowired
    private BiSensitiveMasker sensitiveMasker;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${spring.datasource.url}")
    private String pgUrl;

    @Value("${spring.datasource.username}")
    private String pgUser;

    @Value("${spring.datasource.password}")
    private String pgPassword;

    @Test
    void goldenSql_guardrailBlocksIllegalSql_andRecallsSimilarWithUseCount() {
        String orgId = "org_v22_gold_" + System.currentTimeMillis();

        Map<String, Object> ds = biQueryService.createDatasource(orgId, Map.of(
                "name", "V22本地只读库",
                "dbType", "postgresql",
                "jdbcUrl", pgUrl,
                "username", pgUser,
                "password", pgPassword
        ), "admin:1", "测试管理员");
        Long dsId = Long.parseLong(String.valueOf(ds.get("id")));
        biQueryService.updateAllowedTables(orgId, dsId, List.of("kb_base"), "admin:1", "测试管理员");

        // 1. 非法写入 SQL 与白名单外 SQL 均必须被护栏拒绝入库
        assertThatThrownBy(() -> goldenSqlService.createGoldenSql(orgId, dsId, Map.of(
                "question", "清空知识库",
                "sqlText", "DELETE FROM knowledge.kb_base"
        ), "admin:1", "测试管理员")).isInstanceOf(DenApiException.class);

        assertThatThrownBy(() -> goldenSqlService.createGoldenSql(orgId, dsId, Map.of(
                "question", "查用户表",
                "sqlText", "SELECT * FROM den.den_user LIMIT 5"
        ), "admin:1", "测试管理员")).isInstanceOf(DenApiException.class)
                .hasMessageContaining("白名单");

        // 2. 合法黄金 SQL 正常入库并被相似提问召回，同时 use_count 递增
        Map<String, Object> created = goldenSqlService.createGoldenSql(orgId, dsId, Map.of(
                "question", "统计各组织启用的知识库数量排行",
                "sqlText", "SELECT organization_id, COUNT(*) AS cnt FROM knowledge.kb_base WHERE deleted_flag = FALSE GROUP BY organization_id ORDER BY cnt DESC",
                "description", "仅统计未删除的知识库",
                "tags", List.of("知识库", "运营")
        ), "admin:1", "测试管理员");
        Long goldId = Long.parseLong(String.valueOf(created.get("id")));
        assertThat(String.valueOf(created.get("sqlText")).toUpperCase()).contains("LIMIT 200");

        List<Map<String, Object>> recalled = goldenSqlService.recallTopExamples(orgId, dsId, "查一下各个组织启用知识库数量排名", 3);
        assertThat(recalled).hasSize(1);
        assertThat(String.valueOf(recalled.get(0).get("id"))).isEqualTo(String.valueOf(goldId));

        List<Map<String, Object>> list = goldenSqlService.listGoldenSql(orgId, dsId, "知识库");
        assertThat(list).hasSize(1);
        assertThat(((Number) list.get(0).get("useCount")).intValue()).isEqualTo(1);
    }

    @Test
    void sensitiveGovernance_blocksSecretColumns_andMasksPiiColumns() {
        // 1. 绝密凭证列（password/token/secret）强制拦截，同时放行普通字面量与 prompt_tokens
        assertThatThrownBy(() -> sqlGuardrail.validateAndEnforceLimit(
                "SELECT id, password_enc FROM knowledge.bi_datasource", 50))
                .isInstanceOf(DenApiException.class)
                .hasMessageContaining("高危凭证字段");

        assertThatThrownBy(() -> sqlGuardrail.validateAndEnforceLimit(
                "SELECT id FROM users WHERE access_token = 'abc'", 50))
                .isInstanceOf(DenApiException.class)
                .hasMessageContaining("高危凭证字段");

        String okSql = sqlGuardrail.validateAndEnforceLimit(
                "SELECT model_name, SUM(prompt_tokens) AS total_tokens FROM usage_log WHERE type = 'token' GROUP BY model_name", 50);
        assertThat(okSql.toUpperCase()).contains("LIMIT 50");

        // 2. PII 敏感列脱敏器校验（手机号/身份证/邮箱/银行卡/薪资）
        List<String> cols = List.of("customer_name", "phone", "id_card", "email", "salary");
        List<Map<String, Object>> rows = List.of(Map.of(
                "customer_name", "示例客户",
                "phone", "13" + "0".repeat(9),
                "id_card", "0".repeat(18),
                "email", "sample@example.invalid",
                "salary", 28500
        ));
        BiSensitiveMasker.MaskResult masked = sensitiveMasker.maskRows(
                cols, rows, List.of("crm_customer"),
                List.of("phone", "id_card", "crm_customer.email", "salary"));
        assertThat(masked.maskedColumns()).containsExactly("phone", "id_card", "email", "salary");
        Map<String, Object> row = masked.rows().get(0);
        assertThat(row.get("customer_name")).isEqualTo("示例客户");
        assertThat(row.get("phone")).isEqualTo("130****0000");
        assertThat(row.get("id_card")).isEqualTo("000***********0000");
        assertThat(row.get("email")).isEqualTo("s***@example.invalid");
        assertThat(row.get("salary")).isEqualTo("***");
    }
}
