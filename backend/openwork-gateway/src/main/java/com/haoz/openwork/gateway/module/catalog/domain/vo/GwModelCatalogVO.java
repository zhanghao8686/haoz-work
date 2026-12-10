package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 组织可用模型目录项返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwModelCatalogVO {

    /**
     * 目录项唯一 ID（mdl_ 开头）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 关联的上游提供商 ID
     */
    private String providerId;

    /**
     * 客户端请求时使用的网关模型别名（gwm_ 开头）
     */
    private String gatewayModelId;

    /**
     * 网关转发时实际替换成的上游模型名称
     */
    private String upstreamModelName;

    /**
     * 前端展示的模型名称
     */
    private String displayName;

    /**
     * 每百万输入 Token 单价
     */
    private BigDecimal inputPricePerMillion;

    /**
     * 每百万输出 Token 单价
     */
    private BigDecimal outputPricePerMillion;

    /**
     * 是否为组织默认模型
     */
    private Boolean isDefault;

    /**
     * 是否处于开放启用状态
     */
    private Boolean enabled;
}
