package com.haoz.openwork.common.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 协议接口统一错误返回对象（配合真实 HTTP 状态码 400/401/403/404/429/501 一起返回）。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DenErrorVO {

    /**
     * 错误类型标识（与 code 保持一致，兼容不同客户端读取习惯）
     */
    private String error;

    /**
     * 机器可读的错误码（如 unauthorized、forbidden、feature_disabled）
     */
    private String code;

    /**
     * 给用户或开发者看的中文/英文错误提示说明
     */
    private String message;

    public static DenErrorVO of(String code, String message) {
        return new DenErrorVO(code, code, message);
    }
}
