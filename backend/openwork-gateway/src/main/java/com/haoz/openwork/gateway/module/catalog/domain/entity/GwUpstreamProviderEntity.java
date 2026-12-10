package com.haoz.openwork.gateway.module.catalog.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 上游模型商配置与加密凭据实体，对应 gateway.gw_upstream_provider 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName(value = "gateway.gw_upstream_provider", autoResultMap = true)
public class GwUpstreamProviderEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private String organizationId;

    private String name;

    private String protocolFamily;

    private String baseUrl;

    private String apiKeyEnc;

    private Integer keyVersion;

    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String extraHeadersJson;

    private Integer timeoutMs;

    private Boolean enabledFlag;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
