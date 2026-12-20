package com.haoz.openwork.den.api;

import com.haoz.openwork.common.context.DenRequestContext;

import java.time.Instant;
import java.util.List;

/**
 * 受管资源只需要登录会话标识和活跃时间，不读取会话令牌及其摘要。
 *
 * @author haoz
 * @date 2026-12-20
 */
public interface DenSessionFacade {
    /** 锁定当前有效登录，串行化同一终端的并发确认。 */
    void lockSession(DenRequestContext identity);

    /** 一次读取组织内未撤销且未到期的登录终端。 */
    List<Login> activeLogins(String organizationId);

    /** 仅供服务端匹配回执，不将真实会话 ID 交给后台。 */
    record Login(String id, String userId, Instant lastSeenAt) {}
}
