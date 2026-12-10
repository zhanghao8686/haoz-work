package com.haoz.openwork.den.module.org.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 工作台终端用户实体（对应 den.den_user）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("den.den_user")
public class DenUserEntity {

    /**
     * 用户主键 ID（usr_ + ULID）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 用户登录邮箱（小写规范化）
     */
    private String email;

    /**
     * 用户显示名称
     */
    private String displayName;

    /**
     * 密码哈希值（纯 SSO 用户可空）
     */
    private String passwordHash;

    /**
     * 账号状态：active/disabled
     */
    private String status;

    /**
     * 当前默认活跃组织 ID
     */
    private String activeOrgId;

    /**
     * 最近登录时间
     */
    private LocalDateTime lastLoginAt;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
