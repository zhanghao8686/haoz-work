package com.haoz.openwork.den.module.plugin.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 企业插件细粒度授权实体（对应 den.den_plugin_access）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@TableName("den.den_plugin_access")
public class DenPluginAccessEntity {

    /**
     * 授权记录主键 ID（pga_ 前缀，对应客户端 grantId）
     */
    @TableId(type = IdType.INPUT)
    private String id;

    /**
     * 所属组织 ID
     */
    private String organizationId;

    /**
     * 插件 ID
     */
    private String pluginId;

    /**
     * 授权主体类型（user 成员 / role 角色）
     */
    private String subjectType;

    /**
     * 主体标识（userId 或角色名）
     */
    private String subjectId;

    /**
     * 授权操作人 ID
     */
    private String grantedBy;

    /**
     * 授权时间
     */
    private LocalDateTime createTime;
}
