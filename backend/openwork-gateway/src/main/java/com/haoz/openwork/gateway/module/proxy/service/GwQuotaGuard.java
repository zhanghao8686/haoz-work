package com.haoz.openwork.gateway.module.proxy.service;

/**
 * 网关请求前限流与额度拦截钩子（T6.2 实现真实 Redis RPM 与日/月额度拦截）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface GwQuotaGuard {

    /**
     * 在转发给上游大模型前校验 RPM 与日/月额度，超限时直接抛出 429 异常阻断请求。
     *
     * @param organizationId 组织 ID
     * @param userId         成员用户 ID
     */
    void checkBeforeForward(String organizationId, String userId);
}
