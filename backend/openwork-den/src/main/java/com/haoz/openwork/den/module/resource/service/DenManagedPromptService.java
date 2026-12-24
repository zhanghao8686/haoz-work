package com.haoz.openwork.den.module.resource.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 第二批：企业提示词模板服务（PRM-01、PRM-02、PRM-03）。
 * <p>
 * 区分「企业强制指令（mandatory）」与「员工可选模板（template）」：
 * - 强制指令按 sortOrder 确定顺序在受管问答中各应用一次；
 * - 可选模板支持 text/date/select 变量校验与预览渲染，变量值仅作为纯数据填充。
 *
 * @author haoz
 * @date 2026-12-24
 */
@Service
@RequiredArgsConstructor
public class DenManagedPromptService {

    public static final String MODE_MANDATORY = "mandatory";
    public static final String MODE_TEMPLATE = "template";
    private static final Set<String> VAR_TYPES = Set.of("text", "date", "select");
    private static final Pattern VAR_KEY_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]{0,39}$");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenManagedResourceService resourceService;
    private final ObjectMapper objectMapper;

    /**
     * 管理员表单新增或更新企业提示词（无需手写 JSON，强校验正文、类型、变量与可见范围）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> upsertPrompt(String organizationId, Map<String, Object> body, String actorId) {
        String name = trimToNull(asString(body.get("name")));
        String resourceKey = trimToNull(asString(body.get("resourceKey")));
        String content = trimToNull(asString(body.get("content")));
        String promptMode = normalizePromptMode(asString(body.get("promptMode")));
        String purpose = trimToNull(asString(body.get("purpose")));
        String example = trimToNull(asString(body.get("example")));
        String version = trimToNull(asString(body.get("version")));
        int sortOrder = parseInt(body.get("sortOrder"), 100);
        boolean enabled = body.get("enabled") == null || Boolean.parseBoolean(String.valueOf(body.get("enabled")));

        if (name == null) {
            throw DenApiException.badRequest("invalid_prompt", "提示词标题不能为空");
        }
        if (content == null) {
            throw DenApiException.badRequest("invalid_prompt", "提示词正文不能为空");
        }
        if (resourceKey == null) {
            resourceKey = "prm_" + Integer.toHexString((name + "_" + System.nanoTime()).hashCode());
        }

        String visibility = normalizeVisibility(asString(body.get("visibility")));
        List<String> roles = normalizeStringList(body.get("roles"));
        List<String> userIds = normalizeStringList(body.get("userIds"));
        List<Map<String, Object>> variables = validateVariables(body.get("variables"));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("structuredV2", true);
        payload.put("source", "organization");
        payload.put("promptMode", promptMode);
        payload.put("purpose", purpose != null ? purpose : "");
        payload.put("content", content);
        payload.put("example", example != null ? example : "");
        payload.put("sortOrder", sortOrder);
        payload.put("variables", variables);
        payload.put("visibility", visibility);
        payload.put("roles", roles);
        payload.put("userIds", userIds);

        DenManagedResourceEntity saved = resourceService.upsertResource(
                organizationId, "prompt", resourceKey, name,
                version != null ? version : "1.0.0", payload, null, enabled, actorId);
        return toPromptView(saved);
    }

    /**
     * 员工端拉取当前组织内有权使用的已启用提示词（严格按组织、成员与角色过滤）。
     */
    public List<Map<String, Object>> listAuthorizedPrompts(String organizationId, String userId, String role) {
        List<DenManagedResourceEntity> enabledList = resourceService.listEnabledByOrg(organizationId, "prompt");
        List<Map<String, Object>> result = new ArrayList<>();
        for (DenManagedResourceEntity entity : enabledList) {
            Map<String, Object> payload = parsePayload(entity.getPayloadJson());
            String content = trimToNull(asString(payload.get("content")));
            if (content == null) {
                continue;
            }
            if (!isAuthorized(payload, userId, role)) {
                continue;
            }
            result.add(toPromptView(entity, payload));
        }
        result.sort(Comparator
                .comparing((Map<String, Object> m) -> MODE_MANDATORY.equals(m.get("promptMode")) ? 0 : 1)
                .thenComparingInt(m -> parseInt(m.get("sortOrder"), 100))
                .thenComparing(m -> String.valueOf(m.getOrDefault("resourceKey", ""))));
        return result;
    }

    /**
     * 仅返回当前成员有权生效的企业强制指令（按确定顺序去重，每次问答各应用一次）。
     */
    public List<Map<String, Object>> listMandatoryInstructions(String organizationId, String userId, String role) {
        return listAuthorizedPrompts(organizationId, userId, role).stream()
                .filter(p -> MODE_MANDATORY.equals(p.get("promptMode")))
                .toList();
    }

    /**
     * 校验模板变量并渲染最终提交预览文本（变量值仅作为纯数据替换，不执行脚本、不改变权限）。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> renderTemplate(
            String organizationId, String userId, String role, String promptIdOrKey, Map<String, Object> inputValues) {
        Map<String, Object> prompt = listAuthorizedPrompts(organizationId, userId, role).stream()
                .filter(p -> promptIdOrKey.equals(p.get("id")) || promptIdOrKey.equals(p.get("resourceKey")))
                .findFirst()
                .orElseThrow(() -> DenApiException.notFound("提示词模板不存在、已停用或无权使用"));

        String content = String.valueOf(prompt.getOrDefault("content", ""));
        List<Map<String, Object>> variables = prompt.get("variables") instanceof List<?> raw
                ? (List<Map<String, Object>>) raw : List.of();
        Map<String, Object> values = inputValues != null ? inputValues : Map.of();

        Map<String, String> resolved = new LinkedHashMap<>();
        for (Map<String, Object> varDef : variables) {
            String key = String.valueOf(varDef.getOrDefault("key", "")).trim();
            String label = String.valueOf(varDef.getOrDefault("label", key)).trim();
            String type = String.valueOf(varDef.getOrDefault("type", "text")).trim().toLowerCase(Locale.ROOT);
            boolean required = Boolean.TRUE.equals(varDef.get("required"));
            String defaultVal = trimToNull(asString(varDef.get("defaultValue")));

            String val = trimToNull(asString(values.get(key)));
            if (val == null) {
                val = defaultVal;
            }
            if (required && val == null) {
                throw DenApiException.badRequest("missing_variable", "请填写必填项：" + label);
            }
            if (val != null) {
                if ("date".equals(type)) {
                    try {
                        LocalDate.parse(val);
                    } catch (DateTimeParseException ex) {
                        throw DenApiException.badRequest("invalid_date_variable",
                                "日期格式错误（需为 YYYY-MM-DD）：" + label);
                    }
                } else if ("select".equals(type)) {
                    List<String> options = normalizeStringList(varDef.get("options"));
                    if (!options.isEmpty() && !options.contains(val)) {
                        throw DenApiException.badRequest("invalid_select_variable",
                                "选项不在允许范围内：" + label);
                    }
                }
            }
            resolved.put(key, val != null ? val : "");
        }

        String rendered = content;
        for (Map.Entry<String, String> entry : resolved.entrySet()) {
            Pattern placeholder = Pattern.compile("\\{\\{\\s*" + Pattern.quote(entry.getKey()) + "\\s*\\}\\}");
            rendered = placeholder.matcher(rendered).replaceAll(Matcher.quoteReplacement(entry.getValue()));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("promptId", prompt.get("id"));
        out.put("resourceKey", prompt.get("resourceKey"));
        out.put("name", prompt.get("name"));
        out.put("version", prompt.get("version"));
        out.put("promptMode", prompt.get("promptMode"));
        out.put("source", "organization");
        out.put("renderedContent", rendered);
        out.put("variablesUsed", resolved);
        return out;
    }

    public Map<String, Object> toPromptView(DenManagedResourceEntity entity) {
        return toPromptView(entity, parsePayload(entity.getPayloadJson()));
    }

    private Map<String, Object> toPromptView(DenManagedResourceEntity entity, Map<String, Object> payload) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", entity.getId());
        m.put("organizationId", entity.getOrganizationId());
        m.put("resourceType", "prompt");
        m.put("resourceKey", entity.getResourceKey());
        m.put("name", entity.getName());
        m.put("version", entity.getVersion());
        m.put("enabled", Boolean.TRUE.equals(entity.getEnabledFlag()));
        m.put("source", "organization");
        m.put("promptMode", normalizePromptMode(asString(payload.get("promptMode"))));
        m.put("purpose", asString(payload.getOrDefault("purpose", "")));
        m.put("content", asString(payload.getOrDefault("content", "")));
        m.put("example", asString(payload.getOrDefault("example", "")));
        m.put("sortOrder", parseInt(payload.get("sortOrder"), 100));
        m.put("variables", payload.get("variables") instanceof List<?> ? payload.get("variables") : List.of());
        m.put("visibility", normalizeVisibility(asString(payload.get("visibility"))));
        m.put("roles", normalizeStringList(payload.get("roles")));
        m.put("userIds", normalizeStringList(payload.get("userIds")));
        m.put("payload", payload);
        m.put("updatedAt", entity.getUpdateTime() != null ? entity.getUpdateTime().toString() : null);
        return m;
    }

    private boolean isAuthorized(Map<String, Object> payload, String userId, String role) {
        String visibility = normalizeVisibility(asString(payload.get("visibility")));
        if ("all_members".equals(visibility)) {
            return true;
        }
        List<String> roles = normalizeStringList(payload.get("roles"));
        List<String> userIds = normalizeStringList(payload.get("userIds"));
        return (StringUtils.hasText(role) && roles.contains(role))
                || (StringUtils.hasText(userId) && userIds.contains(userId));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> validateVariables(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw DenApiException.badRequest("invalid_variables", "变量定义必须是数组");
        }
        List<Map<String, Object>> cleaned = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw DenApiException.badRequest("invalid_variables", "变量定义项格式无效");
            }
            Map<String, Object> m = (Map<String, Object>) map;
            String key = trimToNull(asString(m.get("key")));
            String label = trimToNull(asString(m.get("label")));
            String type = trimToNull(asString(m.get("type")));
            if (key == null || !VAR_KEY_PATTERN.matcher(key).matches()) {
                throw DenApiException.badRequest("invalid_variable_key",
                        "变量标识仅支持字母、数字与下划线且以字母开头：" + key);
            }
            if (!seenKeys.add(key)) {
                throw DenApiException.badRequest("duplicate_variable_key", "存在重复的变量标识：" + key);
            }
            String normType = type == null ? "text" : type.toLowerCase(Locale.ROOT);
            if (!VAR_TYPES.contains(normType)) {
                throw DenApiException.badRequest("invalid_variable_type", "不支持的变量类型：" + normType);
            }
            List<String> options = normalizeStringList(m.get("options"));
            if ("select".equals(normType) && options.isEmpty()) {
                throw DenApiException.badRequest("empty_select_options", "下拉选项变量必须提供至少一个选项：" + key);
            }
            Map<String, Object> norm = new LinkedHashMap<>();
            norm.put("key", key);
            norm.put("label", label != null ? label : key);
            norm.put("type", normType);
            norm.put("required", Boolean.TRUE.equals(m.get("required")));
            String defVal = trimToNull(asString(m.get("defaultValue")));
            if (defVal != null) {
                norm.put("defaultValue", defVal);
            }
            if (!options.isEmpty()) {
                norm.put("options", options);
            }
            cleaned.add(norm);
        }
        return cleaned;
    }

    private String normalizePromptMode(String raw) {
        if (MODE_MANDATORY.equalsIgnoreCase(raw)) {
            return MODE_MANDATORY;
        }
        if (raw == null || raw.isBlank() || MODE_TEMPLATE.equalsIgnoreCase(raw)) {
            return MODE_TEMPLATE;
        }
        throw DenApiException.badRequest("invalid_prompt_mode", "不支持的提示词类型（仅支持 mandatory / template）：" + raw);
    }

    private String normalizeVisibility(String raw) {
        if ("restricted".equalsIgnoreCase(raw)) {
            return "restricted";
        }
        return "all_members";
    }

    private List<String> normalizeStringList(Object raw) {
        List<String> list = new ArrayList<>();
        if (raw instanceof List<?> items) {
            for (Object o : items) {
                String s = trimToNull(asString(o));
                if (s != null && !list.contains(s)) {
                    list.add(s);
                }
            }
        } else if (raw instanceof String str && StringUtils.hasText(str)) {
            for (String part : str.split("[,，\n]")) {
                String s = trimToNull(part);
                if (s != null && !list.contains(s)) {
                    list.add(s);
                }
            }
        }
        return list;
    }

    private Map<String, Object> parsePayload(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private int parseInt(Object v, int fallback) {
        if (v instanceof Number n) return n.intValue();
        if (v == null) return fallback;
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException ex) {
            return fallback;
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
}
