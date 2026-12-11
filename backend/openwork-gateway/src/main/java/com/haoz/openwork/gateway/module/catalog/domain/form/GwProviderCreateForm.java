package com.haoz.openwork.gateway.module.catalog.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 新增上游大模型提供商配置的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class GwProviderCreateForm {

    /**
     * 提供商展示名称（如“OpenAI 生产通道”）
     */
    private String name;

    /**
     * 协议类型：openai / anthropic / gemini / openai_compat
     */
    private String protocolFamily;

    /**
     * 上游大模型接口基础地址（如 https://api.openai.com/v1）
     */
    private String baseUrl;

    /**
     * 上游真实 API Key（入库前强制 AES-256-GCM 加密，绝不明文保存或返回）
     */
    private String apiKey;

    /**
     * 转发给上游时附带的额外请求头（不要把密钥放在这里）
     */
    private Map<String, String> extraHeaders;

    /**
     * 请求上游的超时时间（毫秒，默认 120000 即 2 分钟）
     */
    private Integer timeoutMs = 120000;

    /**
     * 是否立即启用该提供商（true=启用，false=停用）
     */
    private Boolean enabled = Boolean.TRUE;

    /**
     * 鉴权模式：org_api_key（默认，使用组织统一密钥）或 member_oauth（使用员工个人 OAuth 凭据）
     */
    private String authMode = "org_api_key";

    /**
     * 成员 OAuth 授权元数据配置（仅 authMode=member_oauth 时使用）
     */
    private Map<String, Object> oauthConfig;
}
