package com.haoz.openwork.den.module.plugin.domain.form;

import lombok.Data;

/**
 * 新建或更新企业内部插件市场入参。
 *
 * @author haoz
 * @date 2026-12-11
 */
@Data
public class DenMarketplaceSaveForm {

    /**
     * 市场唯一标识
     */
    private String slug;

    /**
     * 市场展示名称
     */
    private String name;

    /**
     * 市场描述
     */
    private String description;

    /**
     * 状态（active / disabled，默认 active）
     */
    private String status;
}
