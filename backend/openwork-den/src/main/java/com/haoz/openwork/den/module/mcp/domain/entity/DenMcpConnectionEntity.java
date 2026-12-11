package com.haoz.openwork.den.module.mcp.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.LocalDateTime;

/**
 * 企业受管 MCP 连接实体（对应 den.den_mcp_connection）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "den.den_mcp_connection", autoResultMap = true)
public class DenMcpConnectionEntity {

    /**
     * MCP 连接主键 ID（mcp_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * MCP 连接展示名称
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
     * OAuth2 客户端与端点元数据 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String oauthConfigJson;

    /**
     * OAuth 客户端密钥密文（AES-256-GCM）
     */
    private String oauthClientSecretEnc;

    /**
     * 主密钥版本号
     */
    private String keyVersion;

    /**
     * 最近探测到的工具与资源能力快照 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String capabilitiesJson;

    /**
     * 是否启用
     */
    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean enabled;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
