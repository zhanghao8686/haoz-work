package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade.MemberDetail;
import com.haoz.openwork.den.module.kb.domain.entity.KbAccessEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 同一库的个人和角色授权，供员工过滤与管理端逐项解释有效来源。
 *
 * @author haoz
 * @date 2026-12-20
 */
record KbAudience(String visibility, Set<String> roles, Set<String> userIds) {
    private static final Set<String> ROLES = Set.of("owner", "admin", "member");

    /** 仅消费当前组织、当前库的规则。 */
    static KbAudience from(String visibility, List<KbAccessEntity> rules) {
        return new KbAudience(visibility, subjects(rules, "role"), subjects(rules, "member"));
    }

    /** 按主体类型去重，未知规则不产生授权。 */
    private static Set<String> subjects(List<KbAccessEntity> rules, String type) {
        return rules.stream().filter(rule -> type.equals(rule.getSubjectType()))
                .map(KbAccessEntity::getSubjectId).collect(Collectors.toUnmodifiableSet());
    }

    /** 空集表示不可读，归档、未知模式或角色一律拒绝。 */
    List<String> sources(String status, String userId, String role) {
        if (!"active".equals(status) || userId == null || role == null
                || !ROLES.contains(role)) {
            return List.of();
        }
        if ("all_members".equals(visibility)) {
            return List.of("all_members");
        }
        List<String> sources = new ArrayList<>(2);
        if ("restricted".equals(visibility)) {
            if (userIds.contains(userId)) {
                sources.add("user");
            }
            if (roles.contains(role)) {
                sources.add("role:" + role);
            }
        }
        return sources;
    }

    /** 未传的规则保持原值；从全员切回指定范围时不复活历史遗留规则。 */
    KbAudience change(Map<String, Object> input, List<MemberDetail> directory) {
        String mode = String.valueOf(input.getOrDefault("visibility", visibility));
        if (!Set.of("all_members", "restricted").contains(mode)) {
            throw DenApiException.badRequest("invalid_visibility", "不支持的知识库访问范围");
        }
        boolean reset = !mode.equals(visibility) || "all_members".equals(mode);
        var selectedRoles = subjects(input, "roles", reset ? Set.of() : roles);
        var selectedUsers = subjects(input, "userIds", reset ? Set.of() : userIds);
        if (input.containsKey("memberIds")) {
            var legacy = subjects(input, "memberIds", Set.of());
            if (input.containsKey("userIds") && !legacy.equals(selectedUsers)) {
                throw DenApiException.badRequest("invalid_audience", "新旧成员范围不一致");
            }
            selectedUsers = legacy;
        }
        if (!ROLES.containsAll(selectedRoles) || ("all_members".equals(mode)
                && (!selectedUsers.isEmpty() || !selectedRoles.isEmpty()))) {
            throw DenApiException.badRequest("invalid_audience", "请核对授权模式和角色");
        }
        var active = directory.stream().filter(m -> "active".equals(m.status()) && ROLES.contains(m.role()))
                .collect(Collectors.groupingBy(MemberDetail::userId, Collectors.counting()));
        if (selectedUsers.stream().anyMatch(user -> active.getOrDefault(user, 0L) != 1L)) {
            throw DenApiException.badRequest("invalid_audience", "成员不属于当前组织或已失效，请重新选择");
        }
        return new KbAudience(mode, selectedRoles, selectedUsers);
    }

    /** 非数组、空字符串不能被静默转换为清空权限。 */
    private static Set<String> subjects(Map<String, Object> input, String key, Set<String> fallback) {
        if (!input.containsKey(key)) {
            return fallback;
        }
        if (!(input.get(key) instanceof List<?> values)) {
            throw DenApiException.badRequest("invalid_audience", "授权范围必须为列表");
        }
        var result = new HashSet<String>();
        for (Object item : values) {
            if (!(item instanceof String text) || text.isBlank()) {
                throw DenApiException.badRequest("invalid_audience", "授权对象无效");
            }
            result.add(text.trim());
        }
        return Set.copyOf(result);
    }

    /** 按有效授权差异计算人数；只有确实丢失某来源但仍能访问时才计为保留。 */
    Map<String, Object> impact(String status, KbAudience next, String nextStatus, List<MemberDetail> directory) {
        int added = 0, removed = 0, retained = 0, total = 0;
        for (var member : directory) {
            if (!"active".equals(member.status())) {
                continue;
            }
            var before = sources(status, member.userId(), member.role());
            var after = next.sources(nextStatus, member.userId(), member.role());
            if (after.isEmpty()) {
                if (!before.isEmpty()) {
                    removed++;
                }
            } else {
                total++;
                if (before.isEmpty()) {
                    added++;
                } else if (!after.containsAll(before)) {
                    retained++;
                }
            }
        }
        return Map.of("added", added, "removed", removed, "retainedByOtherSource", retained, "total", total);
    }
}
