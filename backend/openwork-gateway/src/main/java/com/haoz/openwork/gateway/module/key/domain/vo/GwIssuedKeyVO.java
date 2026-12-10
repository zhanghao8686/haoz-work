package com.haoz.openwork.gateway.module.key.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 成员受控网关密钥签发结果返回对象（明文 apiKey 仅此次返回一次，不落明文库）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class GwIssuedKeyVO {

    /**
     * 网关密钥记录唯一 ID（gwk_ 开头）
     */
    private String id;

    /**
     * 绑定的上游提供商 ID（为空表示当前组织通用）
     */
    private String providerId;

    /**
     * 新签发的网关密钥明文（ow_gw_ 开头，只返回这一次）
     */
    private String apiKey;

    /**
     * 密钥前 12 位展示前缀（用于列表展示与排查）
     */
    private String keyPrefix;
}
