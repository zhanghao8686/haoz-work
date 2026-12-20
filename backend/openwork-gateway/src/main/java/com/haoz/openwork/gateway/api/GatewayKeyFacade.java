package com.haoz.openwork.gateway.api;

/**
 * 网关密钥管理跨模块 Facade（供 openwork-den 与 sa-admin 同进程调用）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GatewayKeyFacade {

    /**
     * 撤销指定组织下某成员的全部受控网关密钥，并清理 Redis 缓存。
     *
     * @param organizationId 组织 ID
     * @param userId         成员用户 ID
     * @return 被吊销的密钥数量
     */
    int revokeKeysByMember(String organizationId, String userId);

    /** 停用组织时同时撤销全部终端的网关凭据。 */
    int revokeKeysByOrganization(String organizationId);
}
