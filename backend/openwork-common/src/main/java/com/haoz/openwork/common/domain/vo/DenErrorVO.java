package com.haoz.openwork.common.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * OpenWork 协议层（/v1/**、/api/v1/**）统一错误响应体，配合真实 HTTP 状态码返回。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DenErrorVO {

    private String error;

    private String code;

    private String message;

    public static DenErrorVO of(String code, String message) {
        return new DenErrorVO(code, code, message);
    }
}
