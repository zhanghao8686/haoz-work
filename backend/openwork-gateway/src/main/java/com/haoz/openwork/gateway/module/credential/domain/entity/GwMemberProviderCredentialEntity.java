package com.haoz.openwork.gateway.module.credential.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 成员个人 OAuth 上游凭据实体，对应 gateway.gw_member_provider_credential 表。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName("gateway.gw_member_provider_credential")
public class GwMemberProviderCredentialEntity {

    /**
     * 凭据主键 ID（gmc_ 开头）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 上游提供商 ID
     */
    private String providerId;

    /**
     * 员工用户 ID
     */
    private String userId;

    /**
     * 客户端对齐的凭据集 ID（gcs_ 开头）
     */
    private String credentialSetId;

    /**
     * AES-256-GCM 加密的个人 OAuth 令牌 JSON
     */
    private String tokenEnc;

    /**
     * 主密钥版本号（如 v1/v2）
     */
    private String keyVersion;

    /**
     * 令牌过期时间
     */
    private LocalDateTime expiresAt;

    /**
     * 状态：active（有效）/ revoked（已吊销）
     */
    private String status;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
