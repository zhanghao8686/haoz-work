package net.lab1024.sa.admin.module.business.openwork.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 运营后台组织成员列表项返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class AdminMemberVO {

    /**
     * 成员关系记录 ID
     */
    private String memberId;

    /**
     * 员工用户 ID（usr_ 开头）
     */
    private String userId;

    /**
     * 员工登录邮箱
     */
    private String email;

    /**
     * 员工姓名
     */
    private String displayName;

    /**
     * 组织内角色：owner / admin / member
     */
    private String role;

    /**
     * 成员状态：active 正常 / revoked 已撤权
     */
    private String status;

    /**
     * 加入组织时间
     */
    private LocalDateTime joinedAt;

    /**
     * 撤权时间（未撤权时为空）
     */
    private LocalDateTime revokedAt;
}
