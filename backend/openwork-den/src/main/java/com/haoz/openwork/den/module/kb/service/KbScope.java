package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.common.exception.DenApiException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 员工检索、受管问答和内置工具共用的选择范围，解析不代表授权。
 * @author haoz
 * @date 2026-12-20
 */
public record KbScope(String mode, List<Long> kbIds, List<Long> documentIds) {
    /** 只有明确的全部授权库可不指定编号。 */
    public KbScope {
        kbIds = List.copyOf(kbIds);
        documentIds = List.copyOf(documentIds);
        boolean valid = switch (mode) {
            case "allAuthorized", "none" -> kbIds.isEmpty() && documentIds.isEmpty();
            case "kbs" -> !kbIds.isEmpty() && documentIds.isEmpty();
            case "documents" -> !kbIds.isEmpty() && !documentIds.isEmpty();
            default -> false;
        };
        if (!valid) throw invalid();
    }

    /** 兼容原非空 kbIds；双传必须一致，绝不忽略位置错误的文件范围。 */
    public static KbScope parse(Map<String, Object> request) {
        var scope = parseForAsk(request);
        if ("none".equals(scope.mode())) throw invalid();
        return scope;
    }

    /** 仅问答允许选择无知识来源，是否有模板、技能或指令另由问答服务判定。 */
    static KbScope parseForAsk(Map<String, Object> request) {
        if (request.containsKey("documentIds")) throw invalid();
        var legacy = request.containsKey("kbIds") ? ids(request.get("kbIds")) : null;
        if (!request.containsKey("scope")) {
            if (legacy == null) throw invalid();
            return new KbScope("kbs", legacy, List.of());
        }
        if (!(request.get("scope") instanceof Map<?,?> scope)
                || !Set.of("mode","kbIds","documentIds").containsAll(scope.keySet())
                || !(scope.get("mode") instanceof String mode)) throw invalid();
        List<Long> libraries = scope.containsKey("kbIds") ? ids(scope.get("kbIds")) : List.of();
        List<Long> files = scope.containsKey("documentIds") ? ids(scope.get("documentIds")) : List.of();
        if (legacy != null && !legacy.equals(libraries)) throw invalid();
        return new KbScope(mode, libraries, files);
    }

    /** 编号只允许正整数，无效、溢出、空集和重复均拒绝整个范围。 */
    private static List<Long> ids(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty() || list.size() > 100) throw invalid();
        var values = new LinkedHashSet<Long>();
        for (Object item : list) {
            if (!(item instanceof String || item instanceof Long || item instanceof Integer)) throw invalid();
            String text = String.valueOf(item);
            if (!text.matches("[1-9][0-9]{0,18}")) throw invalid();
            try {
                if (!values.add(Long.parseLong(text))) throw invalid();
            } catch (NumberFormatException ex) {
                throw invalid();
            }
        }
        return values.stream().sorted().toList();
    }

    /** 拒绝小数、截断和无界召回。 */
    public static int topK(Map<String, Object> request) {
        Object raw = request.getOrDefault("topK", 5);
        if (!(raw instanceof Integer || raw instanceof Long) || ((Number) raw).longValue() < 1 || ((Number) raw).longValue() > 20) {
            throw DenApiException.badRequest("invalid_top_k", "返回条数须为 1 至 20 的整数");
        }
        return ((Number) raw).intValue();
    }

    /** 不回显越权对象和原始输入。 */
    private static DenApiException invalid() {
        return DenApiException.badRequest("invalid_scope", "请选择有效的知识库或文件");
    }
}
