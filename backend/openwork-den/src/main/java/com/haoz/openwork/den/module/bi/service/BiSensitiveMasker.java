package com.haoz.openwork.den.module.bi.service;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ChatBI PII 与业务敏感列结果集脱敏器。
 * <p>
 * 仅对管理员配置在数据源 sensitive_columns_json 中的列进行返回前掩码脱敏，
 * 保障页面表格展示与导出 CSV 均不泄露明文手机号、身份证、邮箱、银行卡与薪资等敏感信息。
 *
 * @author haoz
 * @date 2026-12-16
 */
@Component
public class BiSensitiveMasker {

    private static final Pattern MOBILE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern ID_CARD_PATTERN = Pattern.compile("^(\\d{15}|\\d{17}[\\dXx])$");
    private static final Pattern BANK_CARD_PATTERN = Pattern.compile("^\\d{16,19}$");

    /**
     * 对查询结果集按敏感列配置执行原地复制脱敏，并返回实际命中的脱敏列名列表。
     */
    public MaskResult maskRows(
            List<String> columns,
            List<Map<String, Object>> rows,
            Collection<String> referencedTables,
            Collection<String> sensitiveColumns) {
        if (columns == null || columns.isEmpty() || rows == null || rows.isEmpty()
                || sensitiveColumns == null || sensitiveColumns.isEmpty()) {
            return new MaskResult(rows == null ? List.of() : rows, List.of());
        }

        Set<String> globalSensitive = new HashSet<>();
        Map<String, Set<String>> tableScopedSensitive = new LinkedHashMap<>();
        for (String raw : sensitiveColumns) {
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String norm = raw.trim().toLowerCase(Locale.ROOT);
            int dot = norm.lastIndexOf('.');
            if (dot > 0 && dot + 1 < norm.length()) {
                String tbl = norm.substring(0, dot);
                int schemaDot = tbl.lastIndexOf('.');
                if (schemaDot >= 0 && schemaDot + 1 < tbl.length()) {
                    tbl = tbl.substring(schemaDot + 1);
                }
                String col = norm.substring(dot + 1);
                tableScopedSensitive.computeIfAbsent(tbl, k -> new HashSet<>()).add(col);
            } else {
                globalSensitive.add(norm);
            }
        }

        Set<String> activeTableNames = new HashSet<>();
        if (referencedTables != null) {
            for (String t : referencedTables) {
                if (!StringUtils.hasText(t)) {
                    continue;
                }
                String norm = t.trim().replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
                activeTableNames.add(norm);
                int dot = norm.lastIndexOf('.');
                if (dot >= 0 && dot + 1 < norm.length()) {
                    activeTableNames.add(norm.substring(dot + 1));
                }
            }
        }

        Set<String> matchedCols = new LinkedHashSet<>();
        for (String col : columns) {
            if (isColumnMatched(col, globalSensitive, tableScopedSensitive, activeTableNames)) {
                matchedCols.add(col);
            }
        }
        if (matchedCols.isEmpty()) {
            return new MaskResult(rows, List.of());
        }

        List<Map<String, Object>> maskedRows = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            for (String col : matchedCols) {
                Object val = copy.get(col);
                if (val != null) {
                    copy.put(col, maskValue(col, val));
                }
            }
            maskedRows.add(copy);
        }
        return new MaskResult(maskedRows, new ArrayList<>(matchedCols));
    }

    private boolean isColumnMatched(
            String columnName,
            Set<String> globalSensitive,
            Map<String, Set<String>> tableScopedSensitive,
            Set<String> activeTables) {
        if (!StringUtils.hasText(columnName)) {
            return false;
        }
        String colLower = columnName.trim().toLowerCase(Locale.ROOT);
        if (globalSensitive.contains(colLower)) {
            return true;
        }
        if (activeTables.isEmpty()) {
            for (Set<String> cols : tableScopedSensitive.values()) {
                if (cols.contains(colLower)) {
                    return true;
                }
            }
            return false;
        }
        for (String t : activeTables) {
            Set<String> cols = tableScopedSensitive.get(t);
            if (cols != null && cols.contains(colLower)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按值形态与列名智能选择脱敏格式。
     */
    public String maskValue(String columnName, Object rawVal) {
        if (rawVal == null) {
            return null;
        }
        if (rawVal instanceof Number) {
            return "***";
        }
        String s = String.valueOf(rawVal).trim();
        if (s.isEmpty()) {
            return "";
        }
        if (MOBILE_PATTERN.matcher(s).matches()) {
            return s.substring(0, 3) + "****" + s.substring(7);
        }
        if (ID_CARD_PATTERN.matcher(s).matches()) {
            return s.substring(0, 3) + "*".repeat(s.length() - 7) + s.substring(s.length() - 4);
        }
        int at = s.indexOf('@');
        if (at > 0 && at < s.length() - 1) {
            return s.charAt(0) + "***" + s.substring(at);
        }
        if (BANK_CARD_PATTERN.matcher(s).matches()) {
            return s.substring(0, 4) + "********" + s.substring(s.length() - 4);
        }
        if (s.length() <= 2) {
            return "***";
        }
        return s.charAt(0) + "***" + s.charAt(s.length() - 1);
    }

    public record MaskResult(List<Map<String, Object>> rows, List<String> maskedColumns) {}
}
