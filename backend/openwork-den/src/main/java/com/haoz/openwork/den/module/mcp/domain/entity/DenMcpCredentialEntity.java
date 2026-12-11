package com.haoz.openwork.den.module.mcp.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * MCP 加密凭据实体（组织共享凭据 + 成员个人凭据，对应 den.den_mcp_credential）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName("den.den_mcp_credential")
public class DenMcpCredentialEntity {

    /**
     * 凭据主键 ID（mcr_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 关联 MCP 连接 ID
     */
    private String connectionId;

    /**
     * 凭据范围（shared 组织共享 / member 成员个人）
     */
    private String scopeType;

    /**
     * 成员用户 ID（shared 时为空串）
     */
    private String userId;

    /**
     * 加密凭据载荷（AES-256-GCM 密文）
     */
    private String credentialEnc;

    /**
     * 主密钥版本号
     */
    private String keyVersion;

    /**
     * 令牌过期时间（可空）
     */
    private LocalDateTime expiresAt;

    /**
     * 状态（active 有效 / revoked 已吊销）
     */
    private String status;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
