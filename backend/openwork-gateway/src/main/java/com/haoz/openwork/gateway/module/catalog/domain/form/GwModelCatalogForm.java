package com.haoz.openwork.gateway.module.catalog.domain.form;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 组织模型目录项（gwm_*）创建或更新入参。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwModelCatalogForm {

    private String providerId;

    private String gatewayModelId;

    private String upstreamModelName;

    private String displayName;

    private BigDecimal inputPricePerMillion = BigDecimal.ZERO;

    private BigDecimal outputPricePerMillion = BigDecimal.ZERO;

    private Boolean isDefault = Boolean.FALSE;

    private Boolean enabled = Boolean.TRUE;
}
