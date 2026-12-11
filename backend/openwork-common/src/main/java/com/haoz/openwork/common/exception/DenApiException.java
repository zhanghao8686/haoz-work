package com.haoz.openwork.common.exception;

import lombok.Getter;

/**
 * OpenWork 协议层通用异常，携带真实 HTTP 状态码与字符串错误码。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Getter
public class DenApiException extends RuntimeException {

    /**
     * HTTP 状态码（如 400、401、403、404、409、429、501）
     */
    private final int httpStatus;

    /**
     * 协议错误码（如 unauthorized、forbidden、not_found、feature_disabled）
     */
    private final String code;

    public DenApiException(int httpStatus, String code, String message) {
        super(message);
        this.httpStatus = httpStatus;
        this.code = code;
    }

    public static DenApiException unauthorized(String message) {
        return new DenApiException(401, "unauthorized", message);
    }

    public static DenApiException forbidden(String message) {
        return new DenApiException(403, "forbidden", message);
    }

    public static DenApiException notFound(String message) {
        return new DenApiException(404, "not_found", message);
    }

    public static DenApiException badRequest(String code, String message) {
        return new DenApiException(400, code, message);
    }

    public static DenApiException conflict(String code, String message) {
        return new DenApiException(409, code, message);
    }

    public static DenApiException tooManyRequests(String code, String message) {
        return new DenApiException(429, code, message);
    }
}
