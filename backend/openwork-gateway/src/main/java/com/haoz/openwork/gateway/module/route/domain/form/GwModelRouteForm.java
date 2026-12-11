package com.haoz.openwork.gateway.module.route.domain.form;

import lombok.Data;

/**
 * 配置单条多上游主备 Fallback 路由的请求参数。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class GwModelRouteForm {

    /**
     * 目标上游提供商 ID（ipr_ 开头）
     */
    private String providerId;

    /**
     * 该上游对应的真实模型名（如 gpt-4o / claude-sonnet-4-20250514）
     */
    private String upstreamModelId;

    /**
     * 路由优先级（数值越小越优先，默认 20）
     */
    private Integer priority = 20;

    /**
     * 首帧连接超时时间（毫秒，默认 30000）
     */
    private Integer timeoutMs = 30000;

    /**
     * 是否启用该备用路由
     */
    private Boolean enabled = Boolean.TRUE;
}
