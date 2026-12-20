package com.haoz.openwork.gateway.module.proxy.service;

/**
 * 网关请求前限频，日/月硬额度由用量预占事务校验。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GwQuotaGuard {

    /**
     * 在转发给上游大模型前校验 RPM，超限时抛出 429 异常阻断请求。
     *
     * @param organizationId 组织 ID
     * @param userId         成员用户 ID
     */
    void checkBeforeForward(String organizationId, String userId);
}
