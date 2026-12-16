package com.haoz.openwork.den.module.bi.service;

import com.haoz.openwork.common.exception.DenApiException;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 基于 JSqlParser AST 的严格只读 SQL 安全护栏。
 * <p>
 * 强制校验规则：
 * 1. 仅放行单条 SELECT 查询语句，阻断多语句（; 注入）、DDL/DML（INSERT/UPDATE/DELETE/DROP/ALTER/TRUNCATE/GRANT 等）；
 * 2. 阻断 SELECT INTO、系统凭据表（pg_shadow/pg_authid/mysql.user 等）与危险函数（pg_sleep/pg_read_file/load_file 等）；
 * 3. 自动校验并注入 LIMIT 200 上限，防止全表扫描拖垮业务库。
 *
 * @author haoz
 * @date 2026-12-15
 */
@Component
public class BiSqlGuardrail {

    public static final int DEFAULT_MAX_ROWS = 200;

    private static final List<Pattern> FORBIDDEN_PATTERNS = List.of(
            Pattern.compile("\\b(pg_shadow|pg_authid|pg_user|pg_roles|mysql\\.user)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(pg_sleep|pg_read_file|pg_ls_dir|pg_terminate_backend|pg_cancel_backend|lo_import|lo_export|load_file|dblink)\\s*\\(", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\binto\\s+(outfile|dumpfile)\\b", Pattern.CASE_INSENSITIVE)
    );

    /**
     * 绝密凭证列关键词（强制从 Schema Prompt 隐藏且在 SQL 层拦截，不可关闭）。
     */
    private static final List<String> SECRET_COLUMN_KEYWORDS = List.of(
            "password", "passwd", "pwd", "secret", "token", "access_key", "private_key", "api_key", "salt"
    );

    private static final Pattern SINGLE_QUOTED_LITERAL = Pattern.compile("'([^']|'')*'");
    private static final Pattern SQL_IDENTIFIER_PATTERN = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\b");

    /**
     * 判断列名是否属于绝密凭证列。
     */
    public static boolean isSecretColumnName(String columnName) {
        if (!StringUtils.hasText(columnName)) {
            return false;
        }
        String lower = columnName.trim().replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
        // 放行 AI 用量统计中的 tokens 计数字段（如 prompt_tokens / total_tokens）
        if (lower.endsWith("_tokens") || lower.equals("tokens")) {
            return false;
        }
        for (String kw : SECRET_COLUMN_KEYWORDS) {
            if (lower.equals(kw) || lower.contains("_" + kw) || lower.contains(kw + "_")
                    || (lower.endsWith(kw) && lower.length() > kw.length() + 1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校验 SQL 为合法单条只读 SELECT 并强制施加 LIMIT 上限，返回改写后的安全 SQL。
     */
    public String validateAndEnforceLimit(String rawSql, int maxRows) {
        return validateAndEnforceLimit(rawSql, maxRows, null);
    }

    /**
     * 校验 SQL 为合法单条只读 SELECT、强制表白名单校验（兼容 CTE 临时别名）并施加 LIMIT 上限。
     */
    public String validateAndEnforceLimit(String rawSql, int maxRows, Collection<String> allowedTables) {
        int limitCap = maxRows > 0 ? Math.min(maxRows, DEFAULT_MAX_ROWS) : DEFAULT_MAX_ROWS;
        String cleaned = stripCodeFences(rawSql);
        if (!StringUtils.hasText(cleaned)) {
            throw DenApiException.badRequest("empty_sql", "SQL 语句不能为空");
        }
        // 去掉末尾单个分号，防止合法单语句被误判，但内部仍存在分号会被 parseStatements 拦住
        cleaned = cleaned.replaceAll(";\\s*$", "").trim();

        for (Pattern p : FORBIDDEN_PATTERNS) {
            if (p.matcher(cleaned).find()) {
                throw DenApiException.badRequest("sql_forbidden_target", "安全护栏已拦截：SQL 包含受限系统表或危险函数");
            }
        }

        // 绝密凭证列强制拦截（先剥离单引号字符串字面量，避免 WHERE status = 'token' 误伤）
        enforceNoSecretColumns(cleaned);

        Statements stmts;
        try {
            stmts = CCJSqlParserUtil.parseStatements(cleaned);
        } catch (Exception ex) {
            throw DenApiException.badRequest("sql_syntax_error", "SQL 语法解析失败：" + ex.getMessage());
        }

        if (stmts == null || stmts.size() != 1) {
            throw DenApiException.badRequest("sql_multi_statement_blocked", "安全护栏已拦截：仅允许执行单条只读 SELECT 语句");
        }

        Statement stmt = stmts.get(0);
        if (!(stmt instanceof Select select)) {
            throw DenApiException.badRequest("sql_write_blocked",
                    "安全护栏已拦截非只读语句（检测到 " + stmt.getClass().getSimpleName() + "）");
        }

        // 若配置了允许问数的白名单表，借助 JSqlParser TablesNamesFinder 强校验引用的物理表
        if (allowedTables != null && !allowedTables.isEmpty()) {
            enforceAllowedTables(select, allowedTables);
        }

        if (select instanceof PlainSelect plainSelect) {
            if (plainSelect.getIntoTables() != null && !plainSelect.getIntoTables().isEmpty()) {
                throw DenApiException.badRequest("sql_select_into_blocked", "安全护栏已拦截 SELECT INTO 写入语句");
            }
            enforceLimit(plainSelect, limitCap);
            return plainSelect.toString();
        }

        if (select instanceof SetOperationList setOp) {
            Limit existing = setOp.getLimit();
            if (existing == null || exceedsLimit(existing, limitCap)) {
                Limit cap = new Limit();
                cap.setRowCount(new LongValue(limitCap));
                setOp.setLimit(cap);
            }
            return setOp.toString();
        }

        String rendered = select.toString();
        if (!rendered.toLowerCase(Locale.ROOT).contains(" limit ")) {
            rendered = rendered + " LIMIT " + limitCap;
        }
        return rendered;
    }

    /**
     * 提取 SQL 中引用的物理表名集合（用于结果集按表名.列名匹配敏感脱敏规则）。
     */
    public Set<String> extractReferencedTables(String safeSql) {
        if (!StringUtils.hasText(safeSql)) {
            return Set.of();
        }
        try {
            Statement stmt = CCJSqlParserUtil.parse(safeSql);
            return new TablesNamesFinder<>().getTables(stmt);
        } catch (Exception ex) {
            return Set.of();
        }
    }

    private void enforceNoSecretColumns(String cleanedSql) {
        String withoutLiterals = SINGLE_QUOTED_LITERAL.matcher(cleanedSql).replaceAll("''");
        var matcher = SQL_IDENTIFIER_PATTERN.matcher(withoutLiterals);
        while (matcher.find()) {
            String ident = matcher.group(1);
            if (isSecretColumnName(ident)) {
                throw DenApiException.badRequest("sql_secret_column_blocked",
                        "安全护栏已拦截：禁止查询高危凭证字段「" + ident + "」");
            }
        }
    }

    private void enforceAllowedTables(Select select, Collection<String> allowedTables) {
        Set<String> allowedNorm = new HashSet<>();
        for (String t : allowedTables) {
            if (StringUtils.hasText(t)) {
                String clean = stripQuotes(t).toLowerCase(Locale.ROOT);
                allowedNorm.add(clean);
                int dot = clean.lastIndexOf('.');
                if (dot >= 0 && dot + 1 < clean.length()) {
                    allowedNorm.add(clean.substring(dot + 1));
                }
            }
        }
        Set<String> cteNames = new HashSet<>();
        if (select.getWithItemsList() != null) {
            for (WithItem<?> w : select.getWithItemsList()) {
                if (w.getAlias() != null && StringUtils.hasText(w.getAlias().getName())) {
                    cteNames.add(stripQuotes(w.getAlias().getName()).toLowerCase(Locale.ROOT));
                }
            }
        }
        Set<String> referenced = new TablesNamesFinder<>().getTables((Statement) select);
        for (String rawRef : referenced) {
            String fullNorm = stripQuotes(rawRef).toLowerCase(Locale.ROOT);
            int dot = fullNorm.lastIndexOf('.');
            String shortNorm = (dot >= 0 && dot + 1 < fullNorm.length()) ? fullNorm.substring(dot + 1) : fullNorm;
            if (cteNames.contains(shortNorm) || cteNames.contains(fullNorm)) {
                continue;
            }
            if (!allowedNorm.contains(fullNorm) && !allowedNorm.contains(shortNorm)) {
                throw DenApiException.badRequest("sql_table_not_allowed",
                        "安全护栏已拦截：表「" + rawRef + "」不在当前数据源允许问数的白名单范围内");
            }
        }
    }

    private String stripQuotes(String name) {
        return name.trim().replace("\"", "").replace("`", "").replace("[", "").replace("]", "");
    }

    private void enforceLimit(PlainSelect plainSelect, int limitCap) {
        Limit existing = plainSelect.getLimit();
        if (existing == null || exceedsLimit(existing, limitCap)) {
            Limit cap = new Limit();
            cap.setRowCount(new LongValue(limitCap));
            if (existing != null && existing.getOffset() != null) {
                cap.setOffset(existing.getOffset());
            }
            plainSelect.setLimit(cap);
        }
    }

    private boolean exceedsLimit(Limit limit, int cap) {
        if (limit.getRowCount() instanceof LongValue lv) {
            return lv.getValue() > cap || lv.getValue() <= 0;
        }
        return true;
    }

    private String stripCodeFences(String sql) {
        if (sql == null) {
            return "";
        }
        String t = sql.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "");
            int end = t.lastIndexOf("```");
            if (end >= 0) {
                t = t.substring(0, end);
            }
        }
        return t.trim();
    }
}
