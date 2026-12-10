package com.haoz.openwork.gateway.module.catalog.domain.form;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 新增组织可用模型目录项（gwm_* 别名映射）的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwModelCatalogForm {

    /**
     * 关联的上游提供商 ID（ipr_ 开头，必须属于当前组织）
     */
    private String providerId;

    /**
     * 暴露给客户端的网关模型别名（必须以 gwm_ 开头，同组织内唯一）
     */
    private String gatewayModelId;

    /**
     * 上游大模型商实际的模型名（如 gpt-4o、claude-3-7-sonnet）
     */
    private String upstreamModelName;

    /**
     * 给员工在界面上看到的模型名称
     */
    private String displayName;

    /**
     * 每百万输入 Token 单价（用于费用估算，默认 0）
     */
    private BigDecimal inputPricePerMillion = BigDecimal.ZERO;

    /**
     * 每百万输出 Token 单价（用于费用估算，默认 0）
     */
    private BigDecimal outputPricePerMillion = BigDecimal.ZERO;

    /**
     * 是否设为当前组织的默认模型（true 时会自动取消同组织其他默认模型）
     */
    private Boolean isDefault = Boolean.FALSE;

    /**
     * 是否开放给员工使用（true=开放，false=停用）
     */
    private Boolean enabled = Boolean.TRUE;
}
