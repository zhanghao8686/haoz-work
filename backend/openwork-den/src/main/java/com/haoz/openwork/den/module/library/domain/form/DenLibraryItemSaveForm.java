package com.haoz.openwork.den.module.library.domain.form;

import lombok.Data;

import java.util.Map;

/**
 * 保存员工个人资料库条目入参（POST /v1/me/library）。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenLibraryItemSaveForm {

    /**
     * 可选：条目 ID（传值则更新已有条目，留空则新建）
     */
    private String id;

    /**
     * 条目类型（prompt / skill / snippet / config）
     */
    @com.fasterxml.jackson.annotation.JsonAlias("type")
    private String itemType;

    /**
     * 条目展示名称
     */
    private String name;

    /**
     * 条目内容对象
     */
    private Map<String, Object> content;
}
