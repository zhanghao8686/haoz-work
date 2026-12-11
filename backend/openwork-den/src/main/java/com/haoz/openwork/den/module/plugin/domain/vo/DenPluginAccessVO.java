package com.haoz.openwork.den.module.plugin.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 插件授权记录返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenPluginAccessVO {

    /**
     * 授权记录主键 ID（pga_ 前缀）
     */
    private String id;

    /**
     * 插件 ID
     */
    private String pluginId;

    /**
     * 主体类型（user / role）
     */
    private String subjectType;

    /**
     * 主体标识
     */
    private String subjectId;

    /**
     * 授权人 ID
     */
    private String grantedBy;

    /**
     * 授权时间
     */
    private LocalDateTime createTime;
}
