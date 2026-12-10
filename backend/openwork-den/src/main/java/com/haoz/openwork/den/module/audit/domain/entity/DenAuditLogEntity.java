package com.haoz.openwork.den.module.audit.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 企业控制面审计日志实体，对应 den.den_audit_log 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName(value = "den.den_audit_log", autoResultMap = true)
public class DenAuditLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String organizationId;

    private String actorId;

    private String action;

    private String targetType;

    private String targetId;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String summaryJson;

    private String clientIp;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
