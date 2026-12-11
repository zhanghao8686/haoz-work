package com.haoz.openwork.den.module.gateway.domain.vo;

import com.haoz.openwork.gateway.module.catalog.domain.vo.GwModelCatalogVO;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 员工连接组织模型提供商后的返回对象（返回自研网关地址与专属 ow_gw_* 密钥）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenProviderConnectVO {

    /**
     * 模型提供商 ID（与 providerId 一致）
     */
    private String id;

    /**
     * 模型提供商唯一 ID（ipr_ 开头）
     */
    private String providerId;

    /**
     * 提供商展示名称
     */
    private String name;

    /**
     * 协议类型：openai / anthropic / gemini / openai_compat
     */
    private String protocolFamily;

    /**
     * 自研 AI 网关转发入口地址（如 http://127.0.0.1:1024/api/v1/providers/ipr_xxx）
     */
    private String baseUrl;

    /**
     * 本次新签发的成员受控网关密钥（ow_gw_ 开头，仅返回这一次，服务端只存哈希）
     */
    private String apiKey;

    /**
     * 密钥展示前缀（前 12 位，用于界面识别）
     */
    private String keyPrefix;

    /**
     * 该提供商下当前组织可用的模型列表
     */
    private List<GwModelCatalogVO> models;

    /**
     * 完整对齐桌面端 openwork-server cloud-provider-sync 契约的嵌套推理提供商对象
     */
    private DenLlmProvidersVO.DenProviderItemVO inferenceProvider;
}
