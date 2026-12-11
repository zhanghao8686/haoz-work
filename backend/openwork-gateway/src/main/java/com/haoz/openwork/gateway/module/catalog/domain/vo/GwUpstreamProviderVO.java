package com.haoz.openwork.gateway.module.catalog.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 上游大模型提供商脱敏返回对象（绝不回显上游 API Key 明文或密文）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwUpstreamProviderVO {

    /**
     * 上游提供商唯一 ID（ipr_ 开头）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 提供商展示名称
     */
    private String name;

    /**
     * 协议类型：openai / anthropic / gemini / openai_compat
     */
    private String protocolFamily;

    /**
     * 上游 API 基础地址
     */
    private String baseUrl;

    /**
     * 是否已配置上游 API Key（true=已配置，仅作状态标识）
     */
    private Boolean hasApiKey;

    /**
     * 当前加密所使用的主密钥版本号（便于密钥轮换追踪）
     */
    private Integer keyVersion;

    /**
     * 上游请求超时时间（毫秒）
     */
    private Integer timeoutMs;

    /**
     * 是否处于启用状态
     */
    private Boolean enabled;

    /**
     * 鉴权模式：org_api_key（组织托管密钥）或 member_oauth（成员个人 OAuth）
     */
    private String authMode;

    /**
     * 该提供商下挂载的组织模型目录列表
     */
    private List<GwModelCatalogVO> models;
}
