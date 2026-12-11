package com.haoz.openwork.den.module.plugin.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 企业受管插件返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenPluginVO {

    /**
     * 插件主键 ID（plg_ 前缀）
     */
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 所属内部插件市场 ID
     */
    private String marketplaceId;

    /**
     * 唯一标识
     */
    private String slug;

    /**
     * 插件名称
     */
    private String name;

    /**
     * 插件描述
     */
    private String description;

    /**
     * 版本号
     */
    private String version;

    /**
     * 清单对象
     */
    private Map<String, Object> manifest;

    /**
     * 受管配置对象列表
     */
    private List<Map<String, Object>> configObjects;

    /**
     * 绑定的受管 MCP 连接 ID 列表
     */
    private List<String> mcpConnectionIds;

    /**
     * 访问策略（org_all / restricted）
     */
    private String accessMode;

    /**
     * 状态（active / archived）
     */
    private String status;

    /**
     * 授权记录列表（includeAccess=true 时返回）
     */
    private List<DenPluginAccessVO> accessGrants;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
