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
     * 组织开放的模型提供商列表（兼容客户端 llmProviders 字段）
     */
    private List<DenProviderItemVO> llmProviders;

    /**
     * 组织开放的模型提供商列表（兼容客户端 providers 字段，与 llmProviders 内容一致）
     */
    private List<DenProviderItemVO> providers;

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
         * 提供商展示名称（如“公司 OpenAI 通道”）
         */
        private String name;

        /**
         * 协议类型：openai / anthropic / gemini / openai_compat
         */
        private String protocolFamily;

        /**
         * 客户端实际要连接的自研 AI 网关地址（不含上游真实地址）
         */
        private String gatewayBaseUrl;

        /**
         * 该提供商下开放给员工使用的模型列表（gwm_*）
         */
        private List<GwModelCatalogVO> models;
    }
}
