package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 切换当前活跃组织后的返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenSwitchOrgVO {

    /**
     * 切换后的当前组织 ID
     */
    private String activeOrgId;

    /**
     * 切换后的当前组织短标识
     */
    private String activeOrgSlug;

    /**
     * 切换后的组织详情
     */
    private DenOrgSummaryVO organization;
}
