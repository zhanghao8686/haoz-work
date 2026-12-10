package com.haoz.openwork.den.config;

import com.haoz.openwork.common.context.DenRequestContext;

import java.util.Optional;

/**
 * 控制面 Bearer 会话令牌解析接口（由 T3.3a 提供数据库实现）。
 *
 * @author haoz
 * @date 2026-12-10
 */
public interface DenSessionResolver {

    /**
     * 根据原始 Bearer 令牌与可选的组织头解析当前请求上下文。
     *
     * @param rawToken      原始 Bearer 令牌
     * @param headerOrgId   请求头 x-openwork-org-id（可空）
     * @return 有效会话上下文；无效或过期返回 empty
     */
    Optional<DenRequestContext> resolve(String rawToken, String headerOrgId);
}
