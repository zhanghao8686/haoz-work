package com.haoz.openwork.gateway.module.catalog.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 组织可用模型目录与 gwm_* 别名映射实体，对应 gateway.gw_model_catalog 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("gateway.gw_model_catalog")
public class GwModelCatalogEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private String organizationId;

    private String providerId;

    private String gatewayModelId;

    private String upstreamModelName;

    private String displayName;

    private BigDecimal inputPricePerMillion;

    private BigDecimal outputPricePerMillion;

    private Boolean defaultFlag;

    private Boolean enabledFlag;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
