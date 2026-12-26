package com.haoz.openwork.den.module.resource.service;

import com.haoz.openwork.common.exception.DenApiException;
import com.haoz.openwork.den.api.DenOrganizationFacade.MemberDetail;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 资源授权与正文分开，只有明确全员才允许跳过角色和个人匹配。 */
record WorkResourceAccess(String mode, List<String> roles, List<String> userIds) {
    static final WorkResourceAccess NONE = new WorkResourceAccess("restricted", List.of(), List.of());
    private static final Set<String> ROLES = Set.of("member", "owner", "admin");

    /** 统一处理管理员提交及存量字段，任意非法规则都不可扩大范围。 */
    static WorkResourceAccess parse(Map<String, Object> input, WorkResourceAccess previous, boolean directory) {
        if (input == null || !Set.of("mode","roles","userIds","memberIds").containsAll(input.keySet())
                || !(input.get("mode") instanceof String mode) || !Set.of("restricted","all_members").contains(mode)) {
            throw invalid();
        }
        if (!directory && (input.containsKey("userIds") || input.containsKey("memberIds"))) {
            throw DenApiException.forbidden("当前账号无成员目录权限");
        }
        var roles = ids(input.get("roles"));
        var users = input.containsKey("userIds") ? ids(input.get("userIds")) : previous.userIds;
        if (input.containsKey("memberIds")) {
            var legacy = ids(input.get("memberIds"));
            if (input.containsKey("userIds") && !legacy.equals(users)) throw invalid();
            users = legacy;
        }
        if (!ROLES.containsAll(roles) || users.size() > 200 ||
                ("all_members".equals(mode) && (!roles.isEmpty() || !users.isEmpty()))) throw invalid();
        return new WorkResourceAccess(mode, roles, users);
    }

    /** 拒绝错误类型或空元素，不把格式错误当作主动清空。 */
    private static List<String> ids(Object raw) {
        if (!(raw instanceof List<?> list)) throw invalid();
        var result = new TreeSet<String>();
        for (var entry : list) {
            if (!(entry instanceof String value) || value.isBlank() || value.length() > 64) throw invalid();
            result.add(value.strip());
        }
        return List.copyOf(result);
    }

    /** 成员必须是该组织的有效用户，不能用成员记录号或其他租户用户代替。 */
    void validate(List<MemberDetail> members) {
        var active = members.stream().filter(m -> "active".equals(m.status()) && m.revokedAt() == null)
                .collect(Collectors.groupingBy(MemberDetail::userId, Collectors.counting()));
        if (userIds.stream().anyMatch(id -> active.getOrDefault(id,0L) != 1L)) {
            throw DenApiException.badRequest("invalid_audience", "授权成员已失效或不属于当前组织，请重新选择");
        }
    }

    /** 用同一组来源判断可见性、差异、回执和撤回。 */
    List<String> sources(String user, String role) {
        if (user == null || role == null || !ROLES.contains(role)) return List.of();
        if ("all_members".equals(mode)) return List.of("all_members");
        var result = new ArrayList<String>();
        if (userIds.contains(user)) result.add("user");
        if (roles.contains(role)) result.add("role:" + role);
        return result;
    }

    /** 没有目录权限时隐藏个人规则，但不会因此清空它们。 */
    Map<String, Object> view(boolean directory) {
        var access = new LinkedHashMap<String,Object>();
        access.put("mode",mode);
        access.put("roles",roles);
        if (directory) access.put("userIds",userIds);
        return access;
    }

    /** 保存前列明真正失权人及仍有其他授权的成员数。 */
    Impact compare(WorkResourceAccess next, List<MemberDetail> members) {
        var removed = new TreeSet<String>();
        int added = 0, retained = 0, total = 0;
        for (var member : members) {
            if (!"active".equals(member.status()) || member.revokedAt() != null) continue;
            var before = sources(member.userId(),member.role());
            var after = next.sources(member.userId(),member.role());
            if (after.isEmpty()) {
                if (!before.isEmpty()) removed.add(member.userId());
            } else {
                total++;
                if (before.isEmpty()) added++;
                else if (!after.containsAll(before)) retained++;
            }
        }
        return new Impact(added, Set.copyOf(removed), retained, total);
    }

    /** 用户集合仅用于事务内清理，接口与审计仅写人数。 */
    record Impact(int added, Set<String> removed, int retained, int total) {
        /** 复用知识库授权变更预览响应。 */
        Map<String, Object> counts() {
            return Map.of("added",added,"removed",removed.size(),"retainedByOtherSource",retained,"total",total);
        }
    }

    /** 不回显非法对象标识。 */
    private static DenApiException invalid() {
        return DenApiException.badRequest("invalid_audience","请核对范围、角色及指定成员，全员与个人不能混用，最多指定 200 人");
    }
}
