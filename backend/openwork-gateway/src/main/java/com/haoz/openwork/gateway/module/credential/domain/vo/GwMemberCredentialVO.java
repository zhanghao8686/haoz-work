package com.haoz.openwork.gateway.module.credential.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 成员个人 OAuth 上游凭据状态返回对象（绝不回显明文令牌）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class GwMemberCredentialVO {

    /**
     * 凭据主键 ID
     */
    private String id;

    /**
     * 上游提供商 ID
     */
    private String providerId;

    /**
     * 凭据集 ID（gcs_ 开头）
     */
    private String credentialSetId;

    /**
     * 凭据状态：active / revoked
     */
    private String status;

    /**
     * 令牌过期时间
     */
    private LocalDateTime expiresAt;
}
