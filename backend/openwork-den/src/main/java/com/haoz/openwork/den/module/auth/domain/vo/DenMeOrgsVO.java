package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 当前用户所属有效组织列表响应视图（GET /v1/me/orgs）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMeOrgsVO {

    private List<DenOrgSummaryVO> orgs;

    private String activeOrgId;

    private String activeOrgSlug;
}
