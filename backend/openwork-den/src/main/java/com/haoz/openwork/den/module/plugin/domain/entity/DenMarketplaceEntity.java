package com.haoz.openwork.den.module.plugin.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 企业内部插件市场实体（对应 den.den_marketplace）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName("den.den_marketplace")
public class DenMarketplaceEntity {

    /**
     * 市场主键 ID（mkt_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 市场唯一标识
     */
    private String slug;

    /**
     * 市场展示名称
     */
    private String name;

    /**
     * 市场说明
     */
    private String description;

    /**
     * 状态（active 启用 / disabled 停用）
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
