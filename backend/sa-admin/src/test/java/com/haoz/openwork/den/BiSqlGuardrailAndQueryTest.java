package com.haoz.openwork.den;

import com.haoz.openwork.common.context.DenRequestContext;
import com.haoz.openwork.common.context.DenRequestContextHolder;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.common.id.UlidGenerator;
import com.haoz.openwork.den.module.bi.service.BiQueryService;
import com.haoz.openwork.den.module.bi.service.BiSqlGuardrail;
import com.haoz.openwork.den.module.kb.controller.DenKbController;
import net.lab1024.sa.admin.AdminApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 T5.1 JSqlParser AST 只读安全护栏、真实 PG 只读问数、图表推荐与 MCP bi_query 自动暴露。
 *
 * @author haoz
 * @date 2026-12-15
 */
@SpringBootTest(classes = AdminApplication.class)
class BiSqlGuardrailAndQueryTest {

    @Autowired
    private BiSqlGuardrail sqlGuardrail;

    @Autowired
    private BiQueryService biQueryService;

    @Autowired
    private DenKbController denKbController;

    @Value("${spring.datasource.url}")
    private String jdbcUrl;

    @Value("${spring.datasource.username}")
    private String dbUser;

    @Value("${spring.datasource.password}")
    private String dbPassword;

    @AfterEach
    void clearCtx() {
        DenRequestContextHolder.clear();
    }

    @Test
    void shouldBlockWriteAndDangerousSqlAndEnforceLimit200() {
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("DELETE FROM knowledge.kb_base", 200));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("DROP TABLE knowledge.kb_base", 200));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("UPDATE knowledge.kb_base SET name = 'x'", 200));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("SELECT 1; DROP TABLE knowledge.kb_base", 200));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("SELECT pg_sleep(10)", 200));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit("SELECT * FROM pg_shadow", 200));

        String withLimit = sqlGuardrail.validateAndEnforceLimit("SELECT 1 AS a", 200);
        assertTrue(withLimit.toUpperCase().contains("LIMIT 200"), "未带 LIMIT 应自动注入 LIMIT 200");

        String capped = sqlGuardrail.validateAndEnforceLimit("SELECT 1 AS a LIMIT 9999", 200);
        assertTrue(capped.toUpperCase().contains("LIMIT 200"), "超过 200 的 LIMIT 应被封顶为 200");

        // 白名单表强拦截：放行白名单表与 CTE 临时表名，拦截非白名单表
        List<String> whitelist = List.of("dws_sales_order_day", "dim_customer_info");
        String allowedSql = sqlGuardrail.validateAndEnforceLimit(
                "WITH m AS (SELECT * FROM dws_sales_order_day) SELECT * FROM m", 200, whitelist);
        assertTrue(allowedSql.toUpperCase().contains("LIMIT 200"));
        assertThrows(DenApiException.class, () -> sqlGuardrail.validateAndEnforceLimit(
                "SELECT * FROM sys_salary_secret", 200, whitelist));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSyncSchemaExecuteReadOnlySqlRecommendChartAndExposeBiQueryMcp() {
        String orgId = UlidGenerator.nextId("org_b");
        String adminId = UlidGenerator.nextId("usr_b");

        Map<String, Object> ds = biQueryService.createDatasource(orgId, Map.of(
                "name", "本地只读验证库",
                "dbType", "postgresql",
                "jdbcUrl", jdbcUrl,
                "username", dbUser,
                "password", dbPassword), adminId, "Admin");
        Long dsId = Long.parseLong(String.valueOf(ds.get("id")));
        assertTrue(String.valueOf(ds.get("dsNo")).startsWith("DS"));

        try {
            Map<String, Object> syncRes = biQueryService.syncSchema(orgId, dsId);
            assertTrue(((Number) syncRes.get("tableCount")).intValue() >= 0);

            // 真实执行只读聚合查询（按月份趋势 -> 推荐 line）
            Map<String, Object> trendRes = biQueryService.executeManualSql(
                    orgId, dsId,
                    "SELECT '2026-10' AS month_label, 120 AS sales UNION ALL SELECT '2026-11' AS month_label, 180 AS sales",
                    "查看近两个月销售额趋势",
                    adminId);
            assertEquals(2, trendRes.get("rowCount"));
            assertEquals("line", trendRes.get("recommendedChart"));

            // 占比意图 -> 推荐 pie
            Map<String, Object> pieRes = biQueryService.executeManualSql(
                    orgId, dsId,
                    "SELECT '华东' AS region, 60 AS amount UNION ALL SELECT '华南' AS region, 40 AS amount",
                    "各大区销售额占比",
                    adminId);
            assertEquals("pie", pieRes.get("recommendedChart"));

            // 审计日志已记录
            List<Map<String, Object>> logs = biQueryService.listQueryLogs(orgId, 10);
            assertTrue(logs.size() >= 2);

            // MCP tools/list 自动包含 bi_query
            DenRequestContextHolder.set(DenRequestContext.builder()
                    .organizationId(orgId)
                    .userId(adminId)
                    .role("admin")
                    .email("admin@haoz.work")
                    .build());
            Map<String, Object> listResp = denKbController.handleMcp(Map.of(
                    "jsonrpc", "2.0", "id", 10, "method", "tools/list"));
            List<Map<String, Object>> tools = (List<Map<String, Object>>) ((Map<String, Object>) listResp.get("result")).get("tools");
            assertTrue(tools.stream().anyMatch(t -> "bi_query".equals(t.get("name"))));
            assertFalse(tools.isEmpty());
        } finally {
            biQueryService.deleteDatasource(orgId, dsId, adminId, "Admin");
        }
    }
}
