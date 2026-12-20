package com.haoz.openwork.den.module.resource.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 受管资源安全返回对象（仅展示非敏感信息，绝不包含密钥明文或密文）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenManagedResourceVO {

    /**
     * 资源唯一 ID（res_ 开头）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 资源类型：skill / plugin / mcp / prompt
     */
    private String resourceType;

    /**
     * 组织内唯一的资源英文标识
     */
    private String resourceKey;

    /**
     * 资源展示名称
     */
    private String name;

    /**
     * 资源版本号
     */
    private String version;

    /**
     * 资源配置与内容载荷（不含密钥）
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Map<String, Object> payload;

    /**
     * 是否已配置加密凭据（true=已配置，仅作状态标识）
     */
    private Boolean hasSecret;

    /**
     * 是否处于启用状态
     */
    private Boolean enabled;

    /**
     * 最近一次更新时间
     */
    private LocalDateTime updatedAt;
}
