package com.haoz.openwork.gateway.module.route.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import org.apache.ibatis.type.BooleanTypeHandler;

import java.time.LocalDateTime;

/**
 * AI 网关多上游主备 Fallback 路由实体，对应 gateway.gw_model_route 表。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "gateway.gw_model_route", autoResultMap = true)
public class GwModelRouteEntity {

    /**
     * 路由主键 ID（gmr_ 开头）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 对外模型别名（gwm_*）
     */
    private String gatewayModelAlias;

    /**
     * 目标上游提供商 ID
     */
    private String providerId;

    /**
     * 该上游对应的真实模型名
     */
    private String upstreamModelId;

    /**
     * 路由优先级（数值越小越优先，如主上游 10、备用 20）
     */
    private Integer priority;

    /**
     * 首帧连接超时毫秒数
     */
    private Integer timeoutMs;

    /**
     * 是否启用该路由
     */
    @TableField(typeHandler = BooleanTypeHandler.class)
    private Boolean enabled;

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
