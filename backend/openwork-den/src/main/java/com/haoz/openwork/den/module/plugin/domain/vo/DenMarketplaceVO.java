package com.haoz.openwork.den.module.plugin.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 企业内部插件市场返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenMarketplaceVO {

    /**
     * 市场主键 ID（mkt_ 前缀）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 唯一标识
     */
    private String slug;

    /**
     * 展示名称
     */
    private String name;

    /**
     * 描述
     */
    private String description;

    /**
     * 状态（active / disabled）
     */
    private String status;

    /**
     * 该市场下当前用户可见的插件列表（resolved 接口返回）
     */
    private List<DenPluginVO> plugins;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
