package com.haoz.openwork.den.module.kb.service;

import com.haoz.openwork.den.module.kb.domain.entity.KbAccessEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 同一库的个人和角色授权，供员工过滤与管理端逐项解释有效来源。
 *
 * @author haoz
 * @date 2026-12-20
 */
record KbAudience(String visibility, Set<String> roles, Set<String> userIds) {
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
                || !Set.of("owner", "admin", "member").contains(role)) {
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
}
