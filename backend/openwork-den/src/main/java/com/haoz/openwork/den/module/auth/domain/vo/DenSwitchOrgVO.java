package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 切换活跃组织响应视图（POST/PUT /v1/me/active-organization）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenSwitchOrgVO {

    private String activeOrgId;

    private String activeOrgSlug;

    private DenOrgSummaryVO organization;
}
