package com.haoz.openwork.den.module.auth.domain.form;

import lombok.Data;

/**
 * 生成桌面端一次性回跳授权码的请求参数。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
public class DenHandoffCreateForm {

    /**
     * 目标客户端类型（如 desktop 桌面端、cli 命令行，默认 desktop）
     */
    private String clientType = "desktop";
}
