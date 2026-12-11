package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 从上游大模型提供商自动探测到的候选模型信息。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class GwDiscoveredModelVO {

    /**
     * 上游真实模型标识（如 deepseek-chat / gpt-4o / claude-sonnet-4-20250514）
     */
    private String upstreamModelName;

    /**
     * 建议的前端展示名称
     */
    private String displayName;

    /**
     * 自动生成的合规网关模型别名建议（gwm_ 开头）
     */
    private String suggestedGatewayModelId;

    /**
     * 该上游模型是否已经导入当前提供商的组织模型目录
     */
    private Boolean alreadyAdded;
}
