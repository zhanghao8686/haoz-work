package com.haoz.openwork.den.config;

import com.haoz.openwork.common.exception.DenApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 控制面（com.haoz.openwork.den）专属异常处理器，严格返回真实 HTTP 状态码与约定 JSON。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@RestControllerAdvice(basePackages = "com.haoz.openwork.den")
public class DenGlobalExceptionHandler {

    @ExceptionHandler(DenApiException.class)
    public ResponseEntity<Map<String, Object>> handleDenApiException(DenApiException ex) {
        return ResponseEntity.status(ex.getHttpStatus())
                .body(errorBody(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String msg = fieldError != null ? fieldError.getField() + ": " + fieldError.getDefaultMessage() : "Invalid request payload";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(errorBody("invalid_request", msg));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        log.error("Den API unexpected error", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(errorBody("internal_error", "Internal server error"));
    }

    private Map<String, Object> errorBody(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("code", code);
        body.put("message", message);
        return body;
    }
}
