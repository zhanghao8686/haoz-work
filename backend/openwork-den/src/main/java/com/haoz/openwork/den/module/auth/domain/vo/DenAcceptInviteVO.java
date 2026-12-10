package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 员工接受邀请激活账号后的返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenAcceptInviteVO {

    /**
     * 新生成的组织成员记录 ID
     */
    private String memberId;

    /**
     * 加入的企业组织 ID
     */
    private String organizationId;

    /**
     * 员工用户 ID
     */
    private String userId;

    /**
     * 在组织内分配的角色（owner / admin / member）
     */
    private String role;
}
