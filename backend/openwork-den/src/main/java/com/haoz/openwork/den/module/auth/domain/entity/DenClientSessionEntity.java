package com.haoz.openwork.den.module.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 客户端会话令牌实体（对应 den.den_client_session）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("den.den_client_session")
public class DenClientSessionEntity {

    /**
     * 会话主键 ID（ses_ + ULID）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 用户 ID
     */
    private String userId;

    /**
     * 当前绑定活跃组织 ID
     */
    private String organizationId;

    /**
     * Bearer Token SHA-256 哈希
     */
    private String tokenHash;

    /**
     * 客户端类型：desktop/web/cli
     */
    private String clientType;

    /**
     * 令牌过期时间
     */
    private LocalDateTime expiresAt;

    /**
     * 令牌吊销时间
     */
    private LocalDateTime revokedAt;

    /**
     * 最近活跃时间
     */
    private LocalDateTime lastSeenAt;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
