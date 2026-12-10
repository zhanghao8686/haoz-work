package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 当前登录用户信息响应视图（GET /v1/me）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenMeVO {

    private DenUserVO user;

    private String activeOrgId;
}
