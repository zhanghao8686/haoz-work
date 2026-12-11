package com.haoz.openwork.den.module.gateway.domain.vo;

import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 客户端拉取组织可用模型提供商列表的返回对象（GET /v1/llm-providers、/v1/inference-providers）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenLlmProvidersVO {

    /**
     * 组织开放的推理提供商列表（对齐客户端 /v1/inference-providers 的 inferenceProviders 契约）
     */
    private List<DenProviderItemVO> inferenceProviders;

    /**
     * 组织开放的模型提供商列表（兼容客户端 llmProviders 字段）
     */
    private List<DenProviderItemVO> llmProviders;

    /**
     * 组织开放的模型提供商列表（兼容客户端 providers 字段，与 llmProviders 内容一致）
     */
    private List<DenProviderItemVO> providers;

    /**
     * 需要当前成员完成个人 OAuth 授权的上游提供商引导列表
     */
    private List<AuthorizationRequestVO> authorizationRequests;

    /**
     * 成员个人 OAuth 授权引导项。
     */
    @Data
    @Builder
    public static class AuthorizationRequestVO {

        /**
         * 需要授权的上游提供商 ID
         */
        private String providerId;

        /**
         * 上游提供商展示名称
         */
        private String providerName;

        /**
         * 授权提交或引导地址
         */
        private String authorizeUrl;

        /**
         * 提示原因说明
         */
        private String reason;
    }

    /**
     * 单个模型提供商的展示信息与可用模型清单。
     */
    @Data
    @Builder
    public static class DenProviderItemVO {

        /**
         * 模型提供商唯一 ID（ipr_ 开头）
         */
        private String id;

        /**
         * 提供商标识（与 id 一致，对齐客户端 providerId 字段）
         */
        private String providerId;

        /**
         * 提供商展示名称（如“公司 OpenAI 通道”）
         */
        private String name;

        /**
         * 提供商来源类型（固定为 openwork_gateway，表示走企业自研 AI 网关）
         */
        private String source;

        /**
         * 凭据就绪状态：ready / member_auth_required / org_credential_missing
         */
        private String credentialStatus;

        /**
         * 鉴权模式：org_api_key / member_oauth
         */
        private String authMode;

        /**
         * 成员个人 OAuth 凭据集 ID（仅 member_oauth 且已授权时有值）
         */
        private String credentialSetId;

        /**
         * 协议类型：openai / anthropic / gemini / openai_compat
         */
        private String protocolFamily;

        /**
         * 客户端实际要连接的自研 AI 网关地址（不含上游真实地址）
         */
        private String gatewayBaseUrl;

        /**
         * 最近更新时间（ISO-8601 字符串）
         */
        private String updatedAt;

        /**
         * 该提供商下开放给员工使用的模型列表（gwm_*）
         */
        private List<GwModelCatalogVO> models;
    }
}
