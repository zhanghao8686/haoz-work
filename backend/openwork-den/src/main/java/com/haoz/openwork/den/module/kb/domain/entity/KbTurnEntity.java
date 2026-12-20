package com.haoz.openwork.den.module.kb.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.OffsetDateTime;

/** 本人受管轮次。禁止将实体直接序列化到接口、日志或审计。 */
@Getter
@Setter
@TableName(value = "den.den_managed_turn", autoResultMap = true)
public class KbTurnEntity {
    @TableId(type = IdType.INPUT)
    private String id;
    private String organizationId;
    private String memberId;
    private String userId;
    private String workspaceId;
    private String conversationId;
    private String clientMessageId;
    private String parentTurnId;
    private String requestDigest;
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String bindingsJson;
    private String contentEnc;
    private String state;
    private String outcome;
    private String reasonCode;
    private OffsetDateTime expiresAt;
    private OffsetDateTime finishedAt;
    private OffsetDateTime createTime;
    private OffsetDateTime updateTime;
    private String createUserId;
    private String updateUserId;
}
