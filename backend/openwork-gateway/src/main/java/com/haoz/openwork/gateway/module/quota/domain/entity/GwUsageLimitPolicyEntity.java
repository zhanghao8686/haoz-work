package com.haoz.openwork.gateway.module.quota.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 组织与成员周期额度策略实体，对应 gateway.gw_usage_limit_policy 表。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@TableName("gateway.gw_usage_limit_policy")
public class GwUsageLimitPolicyEntity {

    /**
     * 额度策略主键 ID（lim_ 开头）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 生效范围：org_default 组织默认额度 / member 成员专属额度
     */
    private String scopeType;

    /**
     * 目标成员 ID（仅 scopeType=member 时填写）
     */
    private String userId;

    /**
     * 每日最大可用 Token 数（空表示不限制）
     */
    private Long dailyTokenLimit;

    /**
     * 每月最大可用 Token 数（空表示不限制）
     */
    private Long monthlyTokenLimit;

    /**
     * 每日最大可用费用上限（空表示不限制）
     */
    private BigDecimal dailyCostLimit;

    /**
     * 每月最大可用费用上限（空表示不限制）
     */
    private BigDecimal monthlyCostLimit;

    /**
     * 每分钟最大请求数（RPM，默认 60）
     */
    private Integer rpmLimit;

    /**
     * 最近更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
