package com.haoz.openwork.den.module.mcp.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 企业受管 MCP 连接脱敏展示对象（绝不含任何明文或密文密钥）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMcpConnectionVO {

    /**
     * MCP 连接主键 ID（mcp_ 前缀）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 展示名称
     */
    private String name;

    /**
     * 组织内唯一标识
     */
    private String slug;

    /**
     * 传输类型（streamable_http / sse）
     */
    private String transportType;

    /**
     * MCP 服务端点 URL
     */
    private String endpointUrl;

    /**
     * 鉴权模式（none / shared_api_key / member_api_key / member_oauth）
     */
    private String authMode;

    /**
     * 当前用户的凭据就绪状态（ready / member_auth_required / org_credential_missing）
     */
    private String credentialStatus;

    /**
     * 是否已配置组织共享凭据
     */
    private boolean hasSharedCredential;

    /**
     * 当前员工是否已绑定个人凭据
     */
    private boolean hasMemberCredential;

    /**
     * OAuth 非敏感配置元数据（不含 client_secret）
     */
    private Map<String, Object> oauthConfig;

    /**
     * 是否已启用
     */
    private boolean enabled;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
