package com.dc.aftersales.common;

import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiErrors {
    public record ErrorBody(String code, String message, String traceId) { }

    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<ErrorBody> business(ApiProblem error) {
        return response(error.status(), error.code(), error.getMessage());
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> invalid(Exception ignored) {
        return response(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数无效");
    }

    private ResponseEntity<ErrorBody> response(HttpStatus status, String code, String message) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
        if ("UNAUTHENTICATED".equals(code)) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(new ErrorBody(code, message, UUID.randomUUID().toString()));
    }
}
