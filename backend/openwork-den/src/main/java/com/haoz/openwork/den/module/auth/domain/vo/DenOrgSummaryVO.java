package com.haoz.openwork.den.module.auth.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

/**
 * 组织摘要信息视图。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DenOrgSummaryVO {

    private String id;

    private String slug;

    private String name;

    private String status;

    private String role;
}
