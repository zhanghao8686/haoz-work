package com.haoz.openwork.den.module.resource.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 组织受管资源实体（Skills / Plugins / MCP / Prompts），对应 den.den_managed_resource 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName(value = "den.den_managed_resource", autoResultMap = true)
public class DenManagedResourceEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private String organizationId;

    private String resourceType;

    private String resourceKey;

    private String name;

    private String version;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String payloadJson;

    /** 授权规则独立于用户编辑的正文，历史空值表示尚未核准。 */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String accessScope;

    /** 业务版本之外的并发修订号，权限和内容改变均递增。 */
    private Long revision;

    private String secretEnc;

    private Boolean enabledFlag;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
