package com.haoz.openwork.den.module.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 桌面登录一次性授权码实体（对应 den.den_desktop_handoff_code）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("den.den_desktop_handoff_code")
public class DenDesktopHandoffCodeEntity {

    /**
     * 一次性授权码 SHA-256 哈希（主键）
     */
    @TableId(type = IdType.INPUT)
    private String codeHash;

    /**
     * 用户 ID
     */
    private String userId;

    /**
     * 当前活跃组织 ID
     */
    private String organizationId;

    /**
     * 客户端类型：desktop/web/cli
     */
    private String clientType;

    /**
     * 授权码过期时间
     */
    private LocalDateTime expiresAt;

    /**
     * 已消费时间（防重放）
     */
    private LocalDateTime consumedAt;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
