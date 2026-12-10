package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 桌面端使用一次性 grant 换取长期会话令牌入参。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenHandoffExchangeForm {

    private String grant;
}
