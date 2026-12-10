package com.haoz.openwork.gateway.config;

import com.haoz.openwork.common.domain.vo.DenErrorVO;
import com.haoz.openwork.common.exception.DenApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * AI 模型网关（com.haoz.openwork.gateway）专属异常处理器，严格返回真实 HTTP 状态码与 DenErrorVO。
 *
 * @author haoz
 * @date 2026-12-10
 */
@Slf4j
@RestControllerAdvice(basePackages = "com.haoz.openwork.gateway")
public class GatewayGlobalExceptionHandler {

    @ExceptionHandler(DenApiException.class)
    public ResponseEntity<DenErrorVO> handleDenApiException(DenApiException ex) {
        return ResponseEntity.status(ex.getHttpStatus())
                .body(DenErrorVO.of(ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<DenErrorVO> handleValidation(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String msg = fieldError != null ? fieldError.getField() + ": " + fieldError.getDefaultMessage() : "Invalid request payload";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(DenErrorVO.of("invalid_request", msg));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<DenErrorVO> handleUnexpected(Exception ex) {
        log.error("Gateway API unexpected error", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(DenErrorVO.of("internal_error", "Internal gateway error"));
    }
}
