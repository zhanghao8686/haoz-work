package com.haoz.openwork.den.module.library.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 员工个人资料库条目返回对象。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
@Builder
public class DenLibraryItemVO {

    /**
     * 条目主键 ID（lib_ 前缀）
     */
    private String id;

    /**
     * 条目类型（prompt / skill / snippet / config）
     */
    private String itemType;

    /**
     * 条目名称
     */
    private String name;

    /**
     * 条目内容 JSON 对象
     */
    private Map<String, Object> content;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
