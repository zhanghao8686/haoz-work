package com.haoz.openwork.den.module.bi.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.crypto.AesGcmCryptoService;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.audit.service.DenAuditLogService;
import com.haoz.openwork.den.module.bi.dao.BiDatasourceDao;
import com.haoz.openwork.den.module.bi.dao.BiQueryLogDao;
import com.haoz.openwork.den.module.bi.domain.entity.BiDatasourceEntity;
import com.haoz.openwork.den.module.bi.domain.entity.BiQueryLogEntity;
import com.haoz.openwork.den.module.kb.service.KbBaseService;
import com.haoz.openwork.den.module.kb.service.KbEmbeddingClient;
import com.haoz.openwork.den.module.kb.service.KbGraphMetricService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.lab1024.sa.base.module.support.serialnumber.constant.SerialNumberIdEnum;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * 企业受控只读数据源管理、Schema 采集、Text-to-SQL 自动纠错执行与 6 种图表智能推荐服务。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BiQueryService {

    private static final int QUERY_TIMEOUT_SECONDS = 10;

    private final BiDatasourceDao datasourceDao;
    private final BiQueryLogDao queryLogDao;
    private final BiSqlGuardrail sqlGuardrail;
    private final KbBaseService kbBaseService;
    private final KbGraphMetricService graphMetricService;
    private final KbEmbeddingClient embeddingClient;
    private final AesGcmCryptoService cryptoService;
    private final DenAuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    // ==================== 只读数据源 CRUD 与 Schema 采集 ====================

    public List<Map<String, Object>> listDatasources(String organizationId) {
        List<BiDatasourceEntity> list = datasourceDao.selectList(new LambdaQueryWrapper<BiDatasourceEntity>()
                .eq(BiDatasourceEntity::getOrganizationId, organizationId)
                .apply("deleted_flag = FALSE")
                .orderByDesc(BiDatasourceEntity::getUpdateTime));
        return list.stream().map(this::toDatasourceVo).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createDatasource(
            String organizationId, Map<String, Object> body, String actorId, String actorName) {
        String name = trimToNull(asString(body.get("name")));
        String dbType = normalizeDbType(asString(body.get("dbType")));
        String jdbcUrl = trimToNull(asString(body.get("jdbcUrl")));
        String username = trimToNull(asString(body.get("username")));
        String password = asString(body.get("password"));
        if (name == null || jdbcUrl == null || username == null) {
            throw DenApiException.badRequest("invalid_datasource", "请填写数据源名称、JDBC 地址与只读账号");
        }
        validateJdbcUrl(dbType, jdbcUrl);

        BiDatasourceEntity ds = new BiDatasourceEntity();
        ds.setDsNo(kbBaseService.nextBusinessNo(SerialNumberIdEnum.BI_DS_NO, "DS"));
        ds.setOrganizationId(organizationId);
        ds.setName(name);
        ds.setDbType(dbType);
        ds.setJdbcUrl(jdbcUrl);
        ds.setUsername(username);
        ds.setPasswordEnc(cryptoService.encrypt(password == null ? "" : password));
        ds.setSchemaSnapshotJson("[]");
        ds.setStatus("active");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ds.setCreateUserId(actorId);
        ds.setCreateUserName(actorName);
        ds.setCreateTime(now);
        ds.setUpdateUserId(actorId);
        ds.setUpdateUserName(actorName);
        ds.setUpdateTime(now);
        ds.setDeletedFlag(false);

        datasourceDao.insert(ds);
        Long id = ds.getId();
        auditLogService.record(organizationId, actorId, "bi.datasource.create", "bi_datasource", String.valueOf(id),
                Map.of("dsNo", ds.getDsNo(), "name", name, "dbType", dbType));
        return toDatasourceVo(datasourceDao.selectById(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateDatasource(
            String organizationId, Long dsId, Map<String, Object> body, String actorId, String actorName) {
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, dsId);
        if (body.containsKey("name")) {
            String n = trimToNull(asString(body.get("name")));
            if (n != null) ds.setName(n);
        }
        if (body.containsKey("dbType")) {
            ds.setDbType(normalizeDbType(asString(body.get("dbType"))));
        }
        if (body.containsKey("jdbcUrl")) {
            String url = trimToNull(asString(body.get("jdbcUrl")));
            if (url != null) {
                validateJdbcUrl(ds.getDbType(), url);
                ds.setJdbcUrl(url);
            }
        }
        if (body.containsKey("username")) {
            String u = trimToNull(asString(body.get("username")));
            if (u != null) ds.setUsername(u);
        }
        String newPwd = trimToNull(asString(body.get("password")));
        if (newPwd != null) {
            ds.setPasswordEnc(cryptoService.encrypt(newPwd));
        }
        if (body.containsKey("status")) {
            ds.setStatus("disabled".equalsIgnoreCase(asString(body.get("status"))) ? "disabled" : "active");
        }
        ds.setUpdateUserId(actorId);
        ds.setUpdateUserName(actorName);
        ds.setUpdateTime(OffsetDateTime.now(ZoneOffset.UTC));
        datasourceDao.updateById(ds);
        return toDatasourceVo(datasourceDao.selectById(dsId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDatasource(String organizationId, Long dsId, String actorId, String actorName) {
        requireDatasourceInOrg(organizationId, dsId);
        datasourceDao.update(null, new LambdaUpdateWrapper<BiDatasourceEntity>()
                .eq(BiDatasourceEntity::getId, dsId)
                .eq(BiDatasourceEntity::getOrganizationId, organizationId)
                .setSql("deleted_flag = TRUE")
                .set(BiDatasourceEntity::getStatus, "disabled")
                .set(BiDatasourceEntity::getUpdateUserId, actorId)
                .set(BiDatasourceEntity::getUpdateUserName, actorName)
                .set(BiDatasourceEntity::getUpdateTime, OffsetDateTime.now(ZoneOffset.UTC)));
    }

    /**
     * 只读连接目标数据源采集表名、字段名、类型与中文注释快照（最多采集前 60 张业务表）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncSchema(String organizationId, Long dsId) {
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, dsId);
        List<Map<String, Object>> tables = new ArrayList<>();
        try (Connection conn = openReadOnlyConnection(ds)) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
                while (rs.next() && tables.size() < 60) {
                    String tableName = rs.getString("TABLE_NAME");
                    String tableSchema = rs.getString("TABLE_SCHEM");
                    if (tableName == null || tableName.startsWith("pg_") || tableName.startsWith("sql_")) {
                        continue;
                    }
                    List<Map<String, Object>> cols = new ArrayList<>();
                    try (ResultSet colRs = meta.getColumns(catalog, tableSchema, tableName, "%")) {
                        while (colRs.next() && cols.size() < 50) {
                            Map<String, Object> col = new LinkedHashMap<>();
                            col.put("name", colRs.getString("COLUMN_NAME"));
                            col.put("type", colRs.getString("TYPE_NAME"));
                            col.put("comment", colRs.getString("REMARKS"));
                            cols.add(col);
                        }
                    }
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("schema", tableSchema);
                    t.put("table", tableName);
                    t.put("comment", rs.getString("REMARKS"));
                    t.put("columns", cols);
                    tables.add(t);
                }
            }
            String json = objectMapper.writeValueAsString(tables);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            ds.setSchemaSnapshotJson(json);
            ds.setLastSyncedAt(now);
            ds.setUpdateTime(now);
            datasourceDao.updateById(ds);
            return Map.of("datasourceId", String.valueOf(dsId), "tableCount", tables.size(), "tables", tables);
        } catch (Exception ex) {
            throw DenApiException.badRequest("schema_sync_failed", "连接数据源同步表结构失败：" + ex.getMessage());
        }
    }

    // ==================== 自然语言智能问数 & 手工改写 SQL 重跑 ====================

    /**
     * 自然语言问数：匹配已生效企业指标 -> 生成只读 SQL -> JSqlParser 安全校验 -> 限时只读执行（失败自动带错修正 1 轮）-> 推荐图表。
     */
    public Map<String, Object> askNaturalLanguage(
            String organizationId, Long dsId, String question, String actorId) {
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, dsId);
        if (!StringUtils.hasText(question)) {
            throw DenApiException.badRequest("empty_question", "请输入要查询的数据问题");
        }
        long start = System.currentTimeMillis();
        String cleanedQuestion = question.trim();

        // 1. 匹配已生效企业指标
        List<Map<String, Object>> approvedMetrics = graphMetricService.listMetrics(organizationId, null, "approved", null);
        List<Map<String, Object>> matchedMetrics = matchMetrics(cleanedQuestion, approvedMetrics);

        // 2. 生成只读 SQL
        String schemaSummary = buildSchemaPrompt(ds.getSchemaSnapshotJson());
        String metricSummary = buildMetricPrompt(matchedMetrics);
        String rawSql = generateSqlWithLlmOrFallback(organizationId, ds, cleanedQuestion, schemaSummary, metricSummary, matchedMetrics);

        // 3. 安全护栏校验 + 执行（若 SQL 执行出错，带数据库报错回模型修正 1 轮再过护栏重跑）
        String safeSql = null;
        try {
            safeSql = sqlGuardrail.validateAndEnforceLimit(rawSql, BiSqlGuardrail.DEFAULT_MAX_ROWS);
            QueryExecutionResult execRes;
            boolean autoCorrected = false;
            try {
                execRes = executeReadOnlySql(ds, safeSql);
            } catch (SQLException firstErr) {
                Optional<String> repaired = repairSqlWithLlm(organizationId, ds, cleanedQuestion, safeSql, firstErr.getMessage(), schemaSummary);
                if (repaired.isPresent()) {
                    safeSql = sqlGuardrail.validateAndEnforceLimit(repaired.get(), BiSqlGuardrail.DEFAULT_MAX_ROWS);
                    execRes = executeReadOnlySql(ds, safeSql);
                    autoCorrected = true;
                } else {
                    throw firstErr;
                }
            }
            int durationMs = (int) (System.currentTimeMillis() - start);
            String recommendedChart = recommendChartType(execRes.columns(), execRes.rows(), cleanedQuestion);
            String summary = buildResultSummary(cleanedQuestion, execRes.columns(), execRes.rows(), matchedMetrics);
            List<String> followUps = buildFollowUpSuggestions(cleanedQuestion, execRes.columns());

            recordQueryLog(organizationId, dsId, cleanedQuestion, matchedMetrics, safeSql,
                    recommendedChart, execRes.rows().size(), durationMs, "success", null, actorId);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("question", cleanedQuestion);
            result.put("datasourceId", String.valueOf(dsId));
            result.put("datasourceName", ds.getName());
            result.put("matchedMetrics", matchedMetrics);
            result.put("sql", safeSql);
            result.put("autoCorrected", autoCorrected);
            result.put("recommendedChart", recommendedChart);
            result.put("summary", summary);
            result.put("columns", execRes.columns());
            result.put("rows", execRes.rows());
            result.put("rowCount", execRes.rows().size());
            result.put("durationMs", durationMs);
            result.put("followUps", followUps);
            return result;
        } catch (DenApiException blocked) {
            int durationMs = (int) (System.currentTimeMillis() - start);
            recordQueryLog(organizationId, dsId, cleanedQuestion, matchedMetrics, rawSql,
                    null, 0, durationMs, "blocked", blocked.getMessage(), actorId);
            throw blocked;
        } catch (Exception ex) {
            int durationMs = (int) (System.currentTimeMillis() - start);
            recordQueryLog(organizationId, dsId, cleanedQuestion, matchedMetrics, safeSql != null ? safeSql : rawSql,
                    null, 0, durationMs, "failed", ex.getMessage(), actorId);
            throw DenApiException.badRequest("bi_query_failed", "问数执行失败：" + ex.getMessage());
        }
    }

    /**
     * 手工修改只读 SQL 后重跑（强制经过 JSqlParser 只读校验 + LIMIT 200 + 10 秒超时）。
     */
    public Map<String, Object> executeManualSql(
            String organizationId, Long dsId, String rawSql, String question, String actorId) {
        BiDatasourceEntity ds = requireDatasourceInOrg(organizationId, dsId);
        long start = System.currentTimeMillis();
        String labelQuestion = StringUtils.hasText(question) ? question.trim() : "手工微调只读 SQL 查询";
        String safeSql = null;
        try {
            safeSql = sqlGuardrail.validateAndEnforceLimit(rawSql, BiSqlGuardrail.DEFAULT_MAX_ROWS);
            QueryExecutionResult execRes = executeReadOnlySql(ds, safeSql);
            int durationMs = (int) (System.currentTimeMillis() - start);
            String recommendedChart = recommendChartType(execRes.columns(), execRes.rows(), labelQuestion);
            String summary = buildResultSummary(labelQuestion, execRes.columns(), execRes.rows(), List.of());

            recordQueryLog(organizationId, dsId, labelQuestion, List.of(), safeSql,
                    recommendedChart, execRes.rows().size(), durationMs, "success", null, actorId);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("question", labelQuestion);
            result.put("datasourceId", String.valueOf(dsId));
            result.put("datasourceName", ds.getName());
            result.put("matchedMetrics", List.of());
            result.put("sql", safeSql);
            result.put("recommendedChart", recommendedChart);
            result.put("summary", summary);
            result.put("columns", execRes.columns());
            result.put("rows", execRes.rows());
            result.put("rowCount", execRes.rows().size());
            result.put("durationMs", durationMs);
            result.put("followUps", buildFollowUpSuggestions(labelQuestion, execRes.columns()));
            return result;
        } catch (DenApiException blocked) {
            int durationMs = (int) (System.currentTimeMillis() - start);
            recordQueryLog(organizationId, dsId, labelQuestion, List.of(), rawSql,
                    null, 0, durationMs, "blocked", blocked.getMessage(), actorId);
            throw blocked;
        } catch (Exception ex) {
            int durationMs = (int) (System.currentTimeMillis() - start);
            recordQueryLog(organizationId, dsId, labelQuestion, List.of(), safeSql != null ? safeSql : rawSql,
                    null, 0, durationMs, "failed", ex.getMessage(), actorId);
            throw DenApiException.badRequest("bi_sql_exec_failed", "只读 SQL 执行失败：" + ex.getMessage());
        }
    }

    public List<Map<String, Object>> listQueryLogs(String organizationId, int limit) {
        int cap = Math.max(1, Math.min(100, limit <= 0 ? 30 : limit));
        List<BiQueryLogEntity> logs = queryLogDao.selectList(new LambdaQueryWrapper<BiQueryLogEntity>()
                .eq(BiQueryLogEntity::getOrganizationId, organizationId)
                .orderByDesc(BiQueryLogEntity::getCreateTime)
                .last("LIMIT " + cap));
        return logs.stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", String.valueOf(l.getId()));
            m.put("datasourceId", String.valueOf(l.getDatasourceId()));
            m.put("question", l.getQuestion());
            m.put("sql", l.getGeneratedSql());
            m.put("chartType", l.getChartType());
            m.put("rowCount", l.getRowCount());
            m.put("durationMs", l.getDurationMs());
            m.put("status", l.getStatus());
            m.put("errorMessage", l.getErrorMessage());
            m.put("createTime", l.getCreateTime() != null ? l.getCreateTime().toInstant().toString() : null);
            return m;
        }).toList();
    }

    // ==================== 内部工具方法 ====================

    private QueryExecutionResult executeReadOnlySql(BiDatasourceEntity ds, String safeSql) throws SQLException {
        try (Connection conn = openReadOnlyConnection(ds);
             Statement stmt = conn.createStatement()) {
            stmt.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
            stmt.setMaxRows(BiSqlGuardrail.DEFAULT_MAX_ROWS);
            try (ResultSet rs = stmt.executeQuery(safeSql)) {
                ResultSetMetaData meta = rs.getMetaData();
                int colCount = meta.getColumnCount();
                List<String> columns = new ArrayList<>(colCount);
                for (int i = 1; i <= colCount; i++) {
                    String label = meta.getColumnLabel(i);
                    columns.add(StringUtils.hasText(label) ? label : meta.getColumnName(i));
                }
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next() && rows.size() < BiSqlGuardrail.DEFAULT_MAX_ROWS) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= colCount; i++) {
                        Object val = rs.getObject(i);
                        if (val instanceof java.sql.Timestamp || val instanceof java.sql.Date || val instanceof java.time.temporal.Temporal) {
                            row.put(columns.get(i - 1), String.valueOf(val));
                        } else {
                            row.put(columns.get(i - 1), val);
                        }
                    }
                    rows.add(row);
                }
                return new QueryExecutionResult(columns, rows);
            }
        }
    }

    private Connection openReadOnlyConnection(BiDatasourceEntity ds) throws SQLException {
        Properties props = new Properties();
        props.setProperty("user", ds.getUsername());
        props.setProperty("password", cryptoService.decrypt(ds.getPasswordEnc()));
        if ("postgresql".equals(ds.getDbType())) {
            props.setProperty("connectTimeout", "5");
            props.setProperty("socketTimeout", "12");
        }
        Connection conn = DriverManager.getConnection(ds.getJdbcUrl(), props);
        conn.setReadOnly(true);
        conn.setAutoCommit(true);
        return conn;
    }

    private String generateSqlWithLlmOrFallback(
            String organizationId,
            BiDatasourceEntity ds,
            String question,
            String schemaSummary,
            String metricSummary,
            List<Map<String, Object>> matchedMetrics) {
        String systemPrompt = "你是资深企业 BI SQL 专家。请严格基于下方数据库表结构与已审核企业指标口径，编写一条 "
                + ds.getDbType().toUpperCase(Locale.ROOT)
                + " 只读 SELECT SQL 回答用户问题。严禁生成任何 DDL/DML 语句，必须带上清晰的中文或英文列别名，仅输出纯 SQL，不要任何解释文字。";
        String userPrompt = "【表结构】\n" + schemaSummary
                + "\n【已生效企业指标口径】\n" + metricSummary
                + "\n【用户问题】\n" + question;
        Optional<String> llmSql = embeddingClient.completeChat(organizationId, null, systemPrompt, userPrompt);
        if (llmSql.isPresent() && StringUtils.hasText(llmSql.get())) {
            return llmSql.get();
        }
        // 未配置对话模型时的安全降级：优先查询命中指标绑定的物理表或快照中的第一张表
        String targetTable = null;
        for (Map<String, Object> m : matchedMetrics) {
            if (m.get("tableName") != null && StringUtils.hasText(String.valueOf(m.get("tableName")))) {
                targetTable = String.valueOf(m.get("tableName")).trim();
                break;
            }
        }
        if (targetTable == null) {
            targetTable = firstSnapshotTable(ds.getSchemaSnapshotJson());
        }
        if (targetTable == null) {
            throw DenApiException.badRequest("schema_not_synced", "当前数据源尚未同步表结构且未配置对话模型，请先点击「同步表结构」");
        }
        return "SELECT * FROM " + targetTable + " LIMIT 20";
    }

    private Optional<String> repairSqlWithLlm(
            String organizationId, BiDatasourceEntity ds, String question, String failedSql, String dbError, String schemaSummary) {
        String systemPrompt = "你是数据库 SQL 纠错专家。下方只读 SELECT SQL 在 " + ds.getDbType()
                + " 执行报错，请根据表结构与报错信息修正为可执行的单条只读 SELECT SQL，仅输出纯 SQL，不要解释。";
        String userPrompt = "【问题】" + question + "\n【原 SQL】\n" + failedSql + "\n【数据库报错】\n" + dbError + "\n【表结构】\n" + schemaSummary;
        return embeddingClient.completeChat(organizationId, null, systemPrompt, userPrompt);
    }

    /**
     * 按结果集列数、行数、时间列与问题意图智能推荐 6 种图表类型之一：kpi / line / bar / hbar / pie / table。
     */
    public String recommendChartType(List<String> columns, List<Map<String, Object>> rows, String question) {
        if (rows.isEmpty() || columns.isEmpty()) {
            return "table";
        }
        if (rows.size() == 1 && columns.size() <= 3 && isNumericColumn(rows, columns.get(columns.size() - 1))) {
            return "kpi";
        }
        String q = question == null ? "" : question.toLowerCase(Locale.ROOT);
        if (columns.size() >= 2 && isNumericColumn(rows, columns.get(1))) {
            String firstCol = columns.get(0).toLowerCase(Locale.ROOT);
            if (q.contains("占比") || q.contains("分布") || q.contains("构成") || q.contains("比例")) {
                return rows.size() <= 8 ? "pie" : "hbar";
            }
            if (q.contains("趋势") || q.contains("每月") || q.contains("逐月") || q.contains("按天")
                    || firstCol.contains("date") || firstCol.contains("month") || firstCol.contains("day")
                    || firstCol.contains("月份") || firstCol.contains("日期") || firstCol.contains("时间")) {
                return "line";
            }
            if (q.contains("top") || q.contains("排行") || q.contains("排名") || q.contains("前")) {
                return "hbar";
            }
            return rows.size() <= 16 ? "bar" : "table";
        }
        return "table";
    }

    private boolean isNumericColumn(List<Map<String, Object>> rows, String colName) {
        for (Map<String, Object> r : rows) {
            Object v = r.get(colName);
            if (v != null) {
                return v instanceof Number;
            }
        }
        return false;
    }

    private List<Map<String, Object>> matchMetrics(String question, List<Map<String, Object>> approvedMetrics) {
        List<Map<String, Object>> matched = new ArrayList<>();
        String qLower = question.toLowerCase(Locale.ROOT);
        for (Map<String, Object> m : approvedMetrics) {
            String name = String.valueOf(m.getOrDefault("name", ""));
            String code = String.valueOf(m.getOrDefault("code", "")).toLowerCase(Locale.ROOT);
            if ((StringUtils.hasText(name) && question.contains(name))
                    || (StringUtils.hasText(code) && qLower.contains(code))) {
                matched.add(m);
            }
        }
        return matched;
    }

    private String buildResultSummary(
            String question, List<String> columns, List<Map<String, Object>> rows, List<Map<String, Object>> matchedMetrics) {
        if (rows.isEmpty()) {
            return "查询已执行通过，但当前条件下暂无匹配数据。";
        }
        StringBuilder sb = new StringBuilder();
        if (!matchedMetrics.isEmpty()) {
            sb.append("已按企业官方口径「").append(matchedMetrics.get(0).get("name")).append("」统计，");
        }
        sb.append("共返回 ").append(rows.size()).append(" 条记录");
        if (columns.size() >= 2 && isNumericColumn(rows, columns.get(1))) {
            double max = Double.NEGATIVE_INFINITY;
            String maxLabel = "";
            for (Map<String, Object> r : rows) {
                Object v = r.get(columns.get(1));
                if (v instanceof Number n && n.doubleValue() > max) {
                    max = n.doubleValue();
                    maxLabel = String.valueOf(r.get(columns.get(0)));
                }
            }
            if (max > Double.NEGATIVE_INFINITY) {
                sb.append("，其中最高项为「").append(maxLabel).append("」（").append(columns.get(1)).append(" = ").append(max).append("）");
            }
        }
        sb.append("。");
        return sb.toString();
    }

    private List<String> buildFollowUpSuggestions(String question, List<String> columns) {
        List<String> list = new ArrayList<>();
        list.add("按时间维度查看近 6 个月变化趋势");
        if (!columns.isEmpty()) {
            list.add("按「" + columns.get(0) + "」查看前 10 排行与占比");
        }
        list.add("对比同期变化并导出明细数据");
        return list;
    }

    private String buildSchemaPrompt(String schemaJson) {
        if (!StringUtils.hasText(schemaJson) || "[]".equals(schemaJson.trim())) {
            return "（尚未同步表结构）";
        }
        try {
            List<Map<String, Object>> tables = objectMapper.readValue(schemaJson, new TypeReference<>() {});
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> t : tables) {
                if (sb.length() > 3500) break;
                String schema = t.get("schema") != null ? t.get("schema") + "." : "";
                sb.append("表 ").append(schema).append(t.get("table"));
                if (t.get("comment") != null) sb.append("（").append(t.get("comment")).append("）");
                sb.append(": ");
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> cols = (List<Map<String, Object>>) t.getOrDefault("columns", List.of());
                for (int i = 0; i < cols.size(); i++) {
                    if (i > 0) sb.append(", ");
                    Map<String, Object> c = cols.get(i);
                    sb.append(c.get("name")).append(" ").append(c.get("type"));
                    if (c.get("comment") != null) sb.append("[").append(c.get("comment")).append("]");
                }
                sb.append("\n");
            }
            return sb.toString();
        } catch (Exception ex) {
            return schemaJson;
        }
    }

    private String buildMetricPrompt(List<Map<String, Object>> metrics) {
        if (metrics.isEmpty()) return "（无特定命中指标）";
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> m : metrics) {
            sb.append("- ").append(m.get("name")).append(" (").append(m.get("metricNo")).append("): ")
                    .append(m.get("definition"));
            if (m.get("formulaExpr") != null) sb.append("；公式=").append(m.get("formulaExpr"));
            if (m.get("tableName") != null) sb.append("；推荐表=").append(m.get("tableName"));
            sb.append("\n");
        }
        return sb.toString();
    }

    private String firstSnapshotTable(String schemaJson) {
        try {
            List<Map<String, Object>> tables = objectMapper.readValue(schemaJson, new TypeReference<>() {});
            if (!tables.isEmpty()) {
                Map<String, Object> t = tables.get(0);
                String schema = t.get("schema") != null && StringUtils.hasText(String.valueOf(t.get("schema")))
                        ? t.get("schema") + "."
                        : "";
                return schema + t.get("table");
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void recordQueryLog(
            String orgId, Long dsId, String question, List<Map<String, Object>> matchedMetrics,
            String sql, String chartType, int rowCount, int durationMs, String status, String err, String actorId) {
        try {
            BiQueryLogEntity entity = new BiQueryLogEntity();
            entity.setOrganizationId(orgId);
            entity.setDatasourceId(dsId);
            entity.setQuestion(question);
            entity.setMatchedMetricsJson(objectMapper.writeValueAsString(matchedMetrics));
            entity.setGeneratedSql(sql);
            entity.setChartType(chartType);
            entity.setRowCount(rowCount);
            entity.setDurationMs(durationMs);
            entity.setStatus(status);
            entity.setErrorMessage(err != null && err.length() > 500 ? err.substring(0, 500) : err);
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            entity.setCreateUserId(actorId != null ? actorId : "system");
            entity.setCreateTime(now);
            entity.setUpdateUserId(actorId != null ? actorId : "system");
            entity.setUpdateTime(now);
            queryLogDao.insert(entity);
        } catch (Exception ex) {
            log.warn("Failed to save bi_query_log: {}", ex.getMessage());
        }
    }

    private BiDatasourceEntity requireDatasourceInOrg(String organizationId, Long dsId) {
        BiDatasourceEntity ds = datasourceDao.selectById(dsId);
        if (ds == null || Boolean.TRUE.equals(ds.getDeletedFlag()) || !organizationId.equals(ds.getOrganizationId())) {
            throw DenApiException.notFound("数据源不存在");
        }
        return ds;
    }

    private Map<String, Object> toDatasourceVo(BiDatasourceEntity ds) {
        int tableCount = 0;
        try {
            List<?> tables = objectMapper.readValue(ds.getSchemaSnapshotJson(), List.class);
            tableCount = tables.size();
        } catch (Exception ignored) {
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", String.valueOf(ds.getId()));
        vo.put("dsNo", ds.getDsNo());
        vo.put("name", ds.getName());
        vo.put("dbType", ds.getDbType());
        vo.put("jdbcUrl", ds.getJdbcUrl());
        vo.put("username", ds.getUsername());
        vo.put("hasPassword", StringUtils.hasText(ds.getPasswordEnc()));
        vo.put("tableCount", tableCount);
        vo.put("status", ds.getStatus());
        vo.put("lastSyncedAt", ds.getLastSyncedAt() != null ? ds.getLastSyncedAt().toInstant().toString() : null);
        vo.put("updateTime", ds.getUpdateTime() != null ? ds.getUpdateTime().toInstant().toString() : null);
        return vo;
    }

    private String normalizeDbType(String raw) {
        return "mysql".equalsIgnoreCase(raw) ? "mysql" : "postgresql";
    }

    private void validateJdbcUrl(String dbType, String jdbcUrl) {
        String lower = jdbcUrl.toLowerCase(Locale.ROOT);
        if ("postgresql".equals(dbType) && !lower.startsWith("jdbc:postgresql://")) {
            throw DenApiException.badRequest("invalid_jdbc_url", "PostgreSQL JDBC 地址需以 jdbc:postgresql:// 开头");
        }
        if ("mysql".equals(dbType) && !lower.startsWith("jdbc:mysql://")) {
            throw DenApiException.badRequest("invalid_jdbc_url", "MySQL JDBC 地址需以 jdbc:mysql:// 开头");
        }
    }

    private String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private String trimToNull(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private record QueryExecutionResult(List<String> columns, List<Map<String, Object>> rows) {}
}
