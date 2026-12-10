package com.haoz.openwork.den.module.org.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 组织成员与角色关系实体（对应 den.den_organization_member）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("den.den_organization_member")
public class DenOrganizationMemberEntity {

    /**
     * 成员关系主键 ID（mem_ + ULID）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 组织 ID
     */
    private String organizationId;

    /**
     * 用户 ID
     */
    private String userId;

    /**
     * 组织内角色：owner/admin/member
     */
    private String role;

    /**
     * 成员状态：active/revoked
     */
    private String status;

    /**
     * 加入组织时间
     */
    private LocalDateTime joinedAt;

    /**
     * 撤销成员资格时间
     */
    private LocalDateTime revokedAt;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
