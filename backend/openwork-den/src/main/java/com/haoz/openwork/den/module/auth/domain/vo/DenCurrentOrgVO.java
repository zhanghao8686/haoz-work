package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 当前组织详情与功能开关返回对象（GET /v1/org）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenCurrentOrgVO {

    /**
     * 当前组织的概要信息
     */
    private DenOrgSummaryVO organization;

    /** 仅当前登录人的成员关系，用于核对资源清单的归属。 */
    private CurrentMember currentMember;

    public record CurrentMember(String id, String userId) {}

    /**
     * 当前员工在该组织内的角色：owner / admin / member
     */
    private String role;

    /**
     * 当前组织开启或关闭的功能开关集合（如 cloudInstance=false）
     */
    private Map<String, Object> featureFlags;

    /** 只公布员工端已有真实实现且该组织允许的开关。 */
    private Map<String, Boolean> features;

    /** 仅管理员可读的有效成员，使用组织内成员编号。 */
    private List<DirectoryMember> members;

    /** 资料库共享对象，只提供选择成员所需的最小信息。 */
    public record DirectoryMember(String id, DirectoryUser user) {}

    /** 成员展示名和邮箱。 */
    public record DirectoryUser(String name, String email) {}
}
