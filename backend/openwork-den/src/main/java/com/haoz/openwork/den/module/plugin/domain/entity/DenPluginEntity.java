package com.haoz.openwork.den.module.plugin.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import net.lab1024.sa.base.handler.PgJsonbTypeHandler;

import java.time.LocalDateTime;

/**
 * 企业受管插件实体（对应 den.den_plugin）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName(value = "den.den_plugin", autoResultMap = true)
public class DenPluginEntity {

    /**
     * 插件主键 ID（plg_ 前缀）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 所属内部插件市场 ID（可空）
     */
    private String marketplaceId;

    /**
     * 组织内唯一插件标识
     */
    private String slug;

    /**
     * 插件展示名称
     */
    private String name;

    /**
     * 插件功能描述
     */
    private String description;

    /**
     * 插件版本号
     */
    private String version;

    /**
     * 插件清单与 Skills/Commands 定义 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String manifestJson;

    /**
     * 插件受管配置对象列表 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String configObjectsJson;

    /**
     * 绑定的受管 MCP 连接 ID 列表 JSON
     */
    @TableField(typeHandler = PgJsonbTypeHandler.class)
    private String mcpConnectionIdsJson;

    /**
     * 访问策略（org_all 全员可见 / restricted 按授权可见）
     */
    private String accessMode;

    /**
     * 插件状态（active 启用 / archived 已归档）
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
