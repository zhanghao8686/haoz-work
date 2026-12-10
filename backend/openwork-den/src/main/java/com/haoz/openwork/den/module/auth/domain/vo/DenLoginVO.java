package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 邮箱密码登录响应视图（POST /v1/auth/login）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenLoginVO {

    private String token;

    private DenUserVO user;

    private String activeOrgId;

    private DenOrgSummaryVO organization;
}
