package com.haoz.openwork.den.module.org.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 多租户组织实体（对应 den.den_organization）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName(value = "den.den_organization", autoResultMap = true)
public class DenOrganizationEntity {

    /**
     * 组织主键 ID（org_ + ULID）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 组织唯一标识（用于 SSO 与路由）
     */
    private String slug;

    /**
     * 组织名称
     */
    private String name;

    /**
     * 组织状态：active/suspended/archived
     */
    private String status;

    /**
     * 允许最大成员席位数
     */
    private Integer seatLimit;

    /**
     * 组织功能开关配置（JSONB 文本）
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String featureFlagsJson;

    /**
     * 组织允许的最高桌面远程访问级别（off 禁止 / created 仅新任务 / all 全部会话）
     */
    private String maxRemoteAccessMode;

    /**
     * 创建人 ID
     */
    private Long createUserId;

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
