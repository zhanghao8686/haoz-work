package com.haoz.openwork.gateway.module.key.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 成员受控网关密钥实体（ow_gw_* 哈希），对应 gateway.gw_api_key 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("gateway.gw_api_key")
public class GwApiKeyEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private String organizationId;

    private String userId;

    private String providerId;

    private String keyPrefix;

    private String keyHash;

    private String status;

    private LocalDateTime expiresAt;

    private LocalDateTime lastUsedAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
