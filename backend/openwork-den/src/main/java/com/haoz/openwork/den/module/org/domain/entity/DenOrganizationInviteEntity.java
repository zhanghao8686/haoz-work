package com.haoz.openwork.den.module.org.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 组织成员邀请实体（对应 den.den_organization_invite）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("den.den_organization_invite")
public class DenOrganizationInviteEntity {

    /**
     * 邀请主键 ID（inv_ + ULID）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 组织 ID
     */
    private String organizationId;

    /**
     * 被邀请人邮箱（小写）
     */
    private String email;

    /**
     * 预设角色：admin/member
     */
    private String role;

    /**
     * 邀请令牌 SHA-256 哈希
     */
    private String tokenHash;

    /**
     * 邀请状态：pending/accepted/revoked/expired
     */
    private String status;

    /**
     * 过期时间
     */
    private LocalDateTime expiresAt;

    /**
     * 邀请发起人 ID
     */
    private String invitedBy;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
