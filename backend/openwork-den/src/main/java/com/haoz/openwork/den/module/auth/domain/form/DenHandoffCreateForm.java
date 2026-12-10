package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 创建桌面端一次性回跳授权码入参。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenHandoffCreateForm {

    private String clientType = "desktop";
}
