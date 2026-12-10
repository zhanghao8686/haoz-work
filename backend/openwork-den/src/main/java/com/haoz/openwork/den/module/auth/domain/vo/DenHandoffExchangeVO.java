package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 桌面端换码登录响应视图（POST /v1/auth/desktop-handoff/exchange）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenHandoffExchangeVO {

    private DenUserVO user;

    private String token;

    private DenOrgSummaryVO organization;

    private Boolean connectEnabled;
}
