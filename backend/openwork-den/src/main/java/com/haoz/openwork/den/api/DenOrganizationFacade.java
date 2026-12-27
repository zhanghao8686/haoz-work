package com.haoz.openwork.den.api;

import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenOrganizationMemberEntity;
import com.haoz.openwork.den.module.org.domain.entity.DenUserEntity;

import java.util.List;

/**
 * 企业控制面组织与成员管理公开 Facade（供 sa-admin 等模块同进程调用）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface DenOrganizationFacade {

    /** 旧组织保留非知识业务；显式关闭试点后不允许回落到旧分发模式。 */
    enum ManagedWork { LEGACY, DISABLED, KNOWLEDGE }

    /** 组织策略变更须在原事务内通知知识、登录等持有授权数据的模块。 */
    record AccessChange(String organizationId, String userId, String previousRole, String currentRole) {}

    /** 先锁组织再处理授权、文档与轮次；读侧只持有共享锁。 */
    void lockPolicy(String organizationId, boolean exclusive);

    /** 在同一授权窗口内完成校验与异步请求交接，不在事务里等待模型。 */
    <T> T dispatch(String organizationId, java.util.function.Supplier<T> submit);

    /** 按当前有效组织读取首批服务端策略，不使用客户端传入的功能声明。 */
    ManagedWork managedWork(String organizationId);

    /** 仅旧版组织使用集中审批，显式关闭和异常配置都应拒绝。 */
    boolean toolApprovalsEnabled(String organizationId);

    /** 后续批次须由组织分别显式开启。 */
    record ResourceFeatures(ManagedWork mode, boolean templates, boolean skills) {
        /** 按资源类型核对对应批次，未知类型拒绝。 */
        public boolean allows(String type) {
            return mode == ManagedWork.KNOWLEDGE && ("prompt".equals(type) && templates || "skill".equals(type) && skills);
        }
    }

    /** 同一次组织读取同时得到总开关和具体批次的权限。 */
    ResourceFeatures resourceFeatures(String organizationId);

    /** 供后台核对绑定组织状态，不返回组织持久化对象。 */
    boolean isActiveOrganization(String organizationId);

    /**
     * 创建新组织并指定首位所有者。
     */
    DenOrganizationEntity createOrganization(String slug, String name, Integer seatLimit, String ownerEmail, String ownerDisplayName, String ownerRawPassword, Long createUserId);

    /**
     * 发起成员邀请并返回一次性邀请明文令牌（仅返回一次，数据库只存 SHA-256 哈希）。
     */
    String inviteMember(String organizationId, String email, String role, String invitedBy);

    /**
     * 通过邀请令牌接受邀请加入组织（校验过期与席位上限）。
     */
    DenOrganizationMemberEntity acceptInvite(String rawInviteToken, String displayName, String rawPassword);

    /**
     * 调整组织成员角色。
     */
    void updateMemberRole(String organizationId, String userId, String newRole);

    /**
     * 撤销组织成员资格，并联动吊销其网关密钥。
     */
    void revokeMember(String organizationId, String userId);

    /**
     * 校验用户是否为目标组织的有效成员，非成员或组织停用时抛出 403 异常。
     */
    DenOrganizationMemberEntity requireActiveMembership(String organizationId, String userId);

    /**
     * 查询用户所属的全部有效组织列表。
     */
    List<DenOrganizationEntity> listActiveOrganizationsForUser(String userId);

    /**
     * 按邮箱查找或创建终端用户。
     */
    DenUserEntity findOrCreateUser(String email, String displayName, String rawPassword);

    /**
     * 查询全部企业组织列表（可按名称或 slug 关键字过滤）。
     */
    List<DenOrganizationEntity> listOrganizations(String keyword);

    /**
     * 统计指定组织当前有效成员数。
     */
    long countActiveMembers(String organizationId);

    /**
     * 更新组织状态（active/suspended/archived）或最大席位数。
     */
    DenOrganizationEntity updateOrganization(String organizationId, String name, String status, Integer seatLimit);

    /**
     * 查询指定组织的成员明细（含员工邮箱与姓名）。
     */
    List<MemberDetail> listOrganizationMembers(String organizationId);

    /**
     * 管理员重置指定组织成员的登录密码。
     */
    void resetMemberPassword(String organizationId, String userId, String newRawPassword);

    /**
     * 组织成员详情只读投影。
     */
    record MemberDetail(
            String memberId,
            String userId,
            String email,
            String displayName,
            String role,
            String status,
            java.time.LocalDateTime joinedAt,
            java.time.LocalDateTime revokedAt
    ) {}
}
