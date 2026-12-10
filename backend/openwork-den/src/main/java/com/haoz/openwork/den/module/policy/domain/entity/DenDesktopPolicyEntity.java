package com.haoz.openwork.den.module.policy.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 组织桌面安全策略版本实体，对应 den.den_desktop_policy 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName(value = "den.den_desktop_policy", autoResultMap = true)
public class DenDesktopPolicyEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private String organizationId;

    private Integer version;

    private Boolean activeFlag;

    private Boolean sandboxOnlyFlag;

    private Boolean allowLocalProviderKeysFlag;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String policyJson;

    private String publishUserId;

    private LocalDateTime publishedAt;
}
