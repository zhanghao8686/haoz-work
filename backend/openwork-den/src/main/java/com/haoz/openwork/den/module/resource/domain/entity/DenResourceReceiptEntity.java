package com.haoz.openwork.den.module.resource.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 同一组织、成员及登录会话仅保存最近一次有效确认。
 *
 * @author haoz
 * @date 2026-12-20
 */
@Data
@TableName("den.den_resource_receipt")
public class DenResourceReceiptEntity {
    /** 回执编号。 */
    @TableId(type = IdType.INPUT)
    private String id;
    /** 所属组织。 */
    private String organizationId;
    /** 组织成员编号。 */
    private String memberId;
    /** 认证会话编号，不是令牌。 */
    private String clientSessionId;
    /** 成员快照摘要。 */
    private String inventoryRevision;
    /** 应用状态。 */
    private String state;
    /** 失败原因，应用成功时清空。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String reasonCode;
    /** 客户端版本。 */
    private String clientVersion;
    /** 服务端确认时间。 */
    private OffsetDateTime confirmedAt;
    /** 创建用户。 */
    private String createUserId;
    /** 创建时间。 */
    private OffsetDateTime createTime;
    /** 更新用户。 */
    private String updateUserId;
    /** 最后修改时间。 */
    private OffsetDateTime updateTime;
}
