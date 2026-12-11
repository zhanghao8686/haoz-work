package com.haoz.openwork.gateway.module.route.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 多上游主备 Fallback 路由返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class GwModelRouteVO {

    /**
     * 路由唯一 ID
     */
    private String id;

    /**
     * 对外模型别名（gwm_*）
     */
    private String gatewayModelAlias;

    /**
     * 目标上游提供商 ID
     */
    private String providerId;

    /**
     * 该上游对应的真实模型名
     */
    private String upstreamModelId;

    /**
     * 优先级（数值越小越优先）
     */
    private Integer priority;

    /**
     * 首帧连接超时毫秒数
     */
    private Integer timeoutMs;

    /**
     * 是否启用
     */
    private Boolean enabled;
}
