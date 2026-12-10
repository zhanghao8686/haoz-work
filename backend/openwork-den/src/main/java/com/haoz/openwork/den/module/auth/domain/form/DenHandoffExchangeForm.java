package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 桌面端用一次性授权码换取正式登录令牌的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenHandoffExchangeForm {

    /**
     * 浏览器回跳带回的一次性授权码（ow_hnd_ 开头）
     */
    private String grant;
}
