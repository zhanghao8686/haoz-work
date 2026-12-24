package com.haoz.openwork.den.module.resource.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.module.resource.domain.entity.DenManagedResourceEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 第三批：无脚本企业 Skill 导入校验与分发服务（SKL-01、SKL-02）。
 * <p>
 * 强制红线：
 * 1. 解析标准 SKILL.md（YAML frontmatter + Markdown 核对步骤），缺少名称/描述/步骤直接拒绝；
 * 2. 检测到可执行脚本、命令片段或未开放外部工具时明确拒绝并指出原因，绝不执行导入内容；
 * 3. 仅向已授权且启用中的成员下发，停用或撤权后不可再选，绝不覆盖同名个人技能。
 *
 * @author haoz
 * @date 2026-12-24
 */
@Service
@RequiredArgsConstructor
public class DenScriptlessSkillService {

    private static final Set<String> ALLOWED_READONLY_TOOLS = Set.of("kb_search", "knowledge_search");
    private static final Pattern CODE_FENCE_SCRIPT = Pattern.compile(
            "```\\s*(bash|sh|shell|zsh|python|py|javascript|js|ts|typescript|powershell|ps1|cmd|bat|ruby|perl)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DANGEROUS_SCRIPT_REF = Pattern.compile(
            "(#!/bin/|\\bscripts/[\\w.-]+|\\b(python3?|node|bash|sh|curl|wget)\\s+\\S+|\\b(subprocess|os\\.system|Runtime\\.getRuntime|eval\\s*\\(|exec\\s*\\())",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBERED_STEP = Pattern.compile("^\\s*(?:\\d+[.)、]|[-*])\\s+(.+)$");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final DenManagedResourceService resourceService;
    private final ObjectMapper objectMapper;

    /**
     * 解析并校验 SKILL.md 原文，返回可供后台预览的结构化摘要；不合规直接抛 400 并说明原因。
     */
    public Map<String, Object> parseAndValidateSkillMarkdown(String rawMarkdown) {
        if (!StringUtils.hasText(rawMarkdown)) {
            throw DenApiException.badRequest("empty_skill_markdown", "SKILL.md 内容不能为空");
        }
        String text = rawMarkdown.replace("\r\n", "\n").trim();

        // 1. 强拦截可执行脚本与命令片段
        Matcher fenceMatcher = CODE_FENCE_SCRIPT.matcher(text);
        if (fenceMatcher.find()) {
            throw DenApiException.badRequest("skill_script_forbidden",
                    "安全校验拒绝：检测到可执行脚本代码块（" + fenceMatcher.group(1) + "），当前仅允许导入无脚本规则型技能");
        }
        Matcher refMatcher = DANGEROUS_SCRIPT_REF.matcher(text);
        if (refMatcher.find()) {
            throw DenApiException.badRequest("skill_script_forbidden",
                    "安全校验拒绝：检测到脚本引用或命令执行指令（" + refMatcher.group(0).trim() + "），当前仅允许无脚本技能");
        }

        // 2. 解析 YAML frontmatter（--- ... ---）
        Map<String, String> meta = new LinkedHashMap<>();
        String body = text;
        if (text.startsWith("---")) {
            int second = text.indexOf("\n---", 3);
            if (second > 0) {
                String fm = text.substring(3, second).trim();
                body = text.substring(second + 4).trim();
                for (String line : fm.split("\n")) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                        String v = stripQuotes(line.substring(colon + 1).trim());
                        if (!k.isEmpty() && !v.isEmpty()) {
                            meta.put(k, v);
                        }
                    }
                }
            }
        }

        String name = trimToNull(meta.get("name"));
        String description = trimToNull(meta.get("description"));
        String version = trimToNull(meta.get("version"));
        String purpose = trimToNull(meta.get("purpose"));
        String example = trimToNull(meta.get("example"));

        if (name == null) {
            throw DenApiException.badRequest("missing_skill_name",
                    "缺少必需字段：请在 SKILL.md 顶部 frontmatter 中填写 name");
        }
        if (description == null) {
            throw DenApiException.badRequest("missing_skill_description",
                    "缺少必需字段：请在 SKILL.md 顶部 frontmatter 中填写 description");
        }

        // 3. 校验声明的工具列表（仅允许空或只读 kb_search）
        List<String> declaredTools = parseInlineList(meta.get("tools"));
        for (String tool : declaredTools) {
            if (!ALLOWED_READONLY_TOOLS.contains(tool.toLowerCase(Locale.ROOT))) {
                throw DenApiException.badRequest("skill_unsupported_tool",
                        "安全校验拒绝：技能声明了未开放或受限工具「" + tool + "」，当前仅允许无工具或只读 kb_search");
            }
        }

        // 4. 提取核对步骤（要求至少 1 条可执行规则步骤）
        List<String> steps = extractSteps(body);
        if (steps.isEmpty()) {
            throw DenApiException.badRequest("missing_skill_steps",
                    "缺少必需内容：SKILL.md 正文必须包含至少 1 条核对步骤（使用有序列表 1. 或无序列表 -）");
        }

        String normalizedKey = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\u4e00-\\u9fa5_-]+", "-")
                .replaceAll("^-+|-+$", "");
        if (normalizedKey.isEmpty()) {
            normalizedKey = "skill-" + Integer.toHexString(name.hashCode());
        }

        Map<String, Object> parsed = new LinkedHashMap<>();
        parsed.put("valid", true);
        parsed.put("scriptlessVerified", true);
        parsed.put("resourceKey", normalizedKey);
        parsed.put("name", name);
        parsed.put("version", version != null ? version : "1.0.0");
        parsed.put("description", description);
        parsed.put("purpose", purpose != null ? purpose : description);
        parsed.put("example", example != null ? example : "");
        parsed.put("allowedTools", declaredTools);
        parsed.put("steps", steps);
        parsed.put("rawMarkdown", text);
        return parsed;
    }

    /**
     * 管理员导入并保存无脚本企业技能（强制经过无脚本与工具校验）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> upsertScriptlessSkill(String organizationId, Map<String, Object> body, String actorId) {
        String rawMarkdown = asString(body.get("rawMarkdown"));
        Map<String, Object> parsed = parseAndValidateSkillMarkdown(rawMarkdown);

        String resourceKey = trimToNull(asString(body.get("resourceKey")));
        if (resourceKey == null) {
            resourceKey = String.valueOf(parsed.get("resourceKey"));
        }
        String name = trimToNull(asString(body.get("name")));
        if (name == null) {
            name = String.valueOf(parsed.get("name"));
        }
        String version = trimToNull(asString(body.get("version")));
        if (version == null) {
            version = String.valueOf(parsed.get("version"));
        }
        boolean enabled = body.get("enabled") == null || Boolean.parseBoolean(String.valueOf(body.get("enabled")));
        String visibility = "restricted".equalsIgnoreCase(asString(body.get("visibility"))) ? "restricted" : "all_members";
        List<String> roles = normalizeStringList(body.get("roles"));
        List<String> userIds = normalizeStringList(body.get("userIds"));

        Map<String, Object> payload = new LinkedHashMap<>(parsed);
        payload.put("source", "organization");
        payload.put("visibility", visibility);
        payload.put("roles", roles);
        payload.put("userIds", userIds);

        DenManagedResourceEntity saved = resourceService.upsertResource(
                organizationId, "skill", resourceKey, name, version, payload, null, enabled, actorId);
        return toSkillView(saved, payload);
    }

    /**
     * 员工端拉取当前组织有权使用的已启用无脚本企业技能（仅返回 scriptlessVerified=true 条目）。
     */
    public List<Map<String, Object>> listAuthorizedSkills(String organizationId, String userId, String role) {
        List<DenManagedResourceEntity> list = resourceService.listEnabledByOrg(organizationId, "skill");
        List<Map<String, Object>> out = new ArrayList<>();
        for (DenManagedResourceEntity entity : list) {
            Map<String, Object> payload = parsePayload(entity.getPayloadJson());
            if (!Boolean.TRUE.equals(payload.get("scriptlessVerified"))) {
                continue;
            }
            if (!isAuthorized(payload, userId, role)) {
                continue;
            }
            out.add(toSkillView(entity, payload));
        }
        return out;
    }

    /**
     * 推理前严格核验员工对目标企业技能的访问权限与启用状态（撤权或停用立即拒绝）。
     */
    public Map<String, Object> requireAuthorizedSkill(String organizationId, String userId, String role, String skillIdOrKey) {
        if (!StringUtils.hasText(skillIdOrKey)) {
            throw DenApiException.badRequest("invalid_skill", "技能标识不能为空");
        }
        return listAuthorizedSkills(organizationId, userId, role).stream()
                .filter(s -> skillIdOrKey.equals(s.get("id")) || skillIdOrKey.equals(s.get("resourceKey")))
                .findFirst()
                .orElseThrow(() -> DenApiException.forbidden("企业技能不存在、已停用或当前账号无权使用"));
    }

    private Map<String, Object> toSkillView(DenManagedResourceEntity entity, Map<String, Object> payload) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", entity.getId());
        m.put("organizationId", entity.getOrganizationId());
        m.put("resourceType", "skill");
        m.put("resourceKey", entity.getResourceKey());
        m.put("name", entity.getName());
        m.put("version", entity.getVersion());
        m.put("enabled", Boolean.TRUE.equals(entity.getEnabledFlag()));
        m.put("source", "organization");
        m.put("scriptlessVerified", Boolean.TRUE.equals(payload.get("scriptlessVerified")));
        m.put("description", asString(payload.getOrDefault("description", "")));
        m.put("purpose", asString(payload.getOrDefault("purpose", "")));
        m.put("example", asString(payload.getOrDefault("example", "")));
        m.put("steps", payload.get("steps") instanceof List<?> ? payload.get("steps") : List.of());
        m.put("rawMarkdown", asString(payload.getOrDefault("rawMarkdown", "")));
        m.put("visibility", "restricted".equalsIgnoreCase(asString(payload.get("visibility"))) ? "restricted" : "all_members");
        m.put("roles", normalizeStringList(payload.get("roles")));
        m.put("userIds", normalizeStringList(payload.get("userIds")));
        m.put("updatedAt", entity.getUpdateTime() != null ? entity.getUpdateTime().toString() : null);
        return m;
    }

    private boolean isAuthorized(Map<String, Object> payload, String userId, String role) {
        String visibility = "restricted".equalsIgnoreCase(asString(payload.get("visibility"))) ? "restricted" : "all_members";
        if ("all_members".equals(visibility)) {
            return true;
        }
        List<String> roles = normalizeStringList(payload.get("roles"));
        List<String> userIds = normalizeStringList(payload.get("userIds"));
        return (StringUtils.hasText(role) && roles.contains(role))
                || (StringUtils.hasText(userId) && userIds.contains(userId));
    }

    private List<String> extractSteps(String body) {
        List<String> steps = new ArrayList<>();
        for (String line : body.split("\n")) {
            Matcher m = NUMBERED_STEP.matcher(line);
            if (m.matches()) {
                String step = m.group(1).trim();
                if (!step.isEmpty()) {
                    steps.add(step);
                }
            }
        }
        return steps;
    }

    private List<String> parseInlineList(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        String cleaned = raw.trim();
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        List<String> items = new ArrayList<>();
        for (String part : cleaned.split("[,，]")) {
            String s = stripQuotes(part.trim());
            if (!s.isEmpty()) {
                items.add(s);
            }
        }
        return items;
    }

    private String stripQuotes(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1).trim();
        }
        return s;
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

    private String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private String trimToNull(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }
}
