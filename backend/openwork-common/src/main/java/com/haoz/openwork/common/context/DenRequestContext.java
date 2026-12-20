package com.haoz.openwork.common.context;

import lombok.Builder;
import lombok.Getter;

/**
 * 当前控制面请求的已认证用户与组织上下文。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Getter
@Builder
public class DenRequestContext {

    /**
     * 会话 ID
     */
    private final String sessionId;

    /**
     * 当前登录终端用户 ID
     */
    private final String userId;

    /**
     * 用户邮箱
     */
    private final String email;

    /**
     * 当前生效组织 ID（由请求头 x-openwork-org-id 或会话默认组织决定）
     */
    private final String organizationId;

    /** 当前组织的成员记录 ID，未选择组织时为空。 */
    private final String orgMemberId;

    /**
     * 用户在当前组织内的角色（owner/admin/member）
     */
    private final String role;
}
