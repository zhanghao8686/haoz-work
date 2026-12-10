package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 员工所属组织列表查询返回对象（GET /v1/me/orgs）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMeOrgsVO {

    /**
     * 当前员工加入的所有有效组织列表
     */
    private List<DenOrgSummaryVO> orgs;

    /**
     * 当前正在使用的组织 ID
     */
    private String activeOrgId;

    /**
     * 当前正在使用的组织短标识
     */
    private String activeOrgSlug;
}
