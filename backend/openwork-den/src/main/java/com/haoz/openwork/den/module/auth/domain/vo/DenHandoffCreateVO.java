package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 桌面端一次性授权码创建响应视图（POST /v1/auth/desktop-handoff/create）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenHandoffCreateVO {

    private String grant;

    private String expiresAt;
}
