package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 当前组织上下文与功能开关响应视图（GET /v1/org）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenCurrentOrgVO {

    private DenOrgSummaryVO organization;

    private String role;

    private Map<String, Object> featureFlags;
}
