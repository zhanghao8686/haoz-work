package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 组织模型目录项安全视图。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwModelCatalogVO {

    private String id;

    private String organizationId;

    private String providerId;

    private String gatewayModelId;

    private String upstreamModelName;

    private String displayName;

    private BigDecimal inputPricePerMillion;

    private BigDecimal outputPricePerMillion;

    private Boolean isDefault;

    private Boolean enabled;
}
