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
}
