package com.haoz.openwork.den.module.plugin.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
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

    /** 仅详情附带新版目录。复用本次鉴权后的插件清单，不重复下发配置和授权信息。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public ResolvedItem getItem() {
        if (plugins == null) return null;
        var visible = plugins.stream()
                .map(plugin -> new Summary(plugin.getId(), plugin.getName(), plugin.getDescription(), plugin.getStatus()))
                .toList();
        return new ResolvedItem(new Summary(id, name, description, status), visible);
    }

    /** 员工端只读市场目录。 */
    public record ResolvedItem(Summary marketplace, List<Summary> plugins) {}

    /** 市场与插件的共用摘要，不表示已获得安装或执行权限。 */
    public record Summary(String id, String name, String description, String status) {}
}
