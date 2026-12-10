package com.haoz.openwork.den.module.auth.domain.vo;

import lombok.Builder;
import lombok.Data;

/**
 * 桌面端一次性授权码生成返回对象。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
public class DenHandoffCreateVO {

    /**
     * 一次性回跳授权码（ow_hnd_ 开头，120 秒内有效且只能换一次）
     */
    private String grant;

    /**
     * 授权码过期时间
     */
    private String expiresAt;
}
