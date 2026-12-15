package com.emotioncompanion;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

final class ApiException extends RuntimeException {
    final int status;
    final String code;
    final String turnId;

    ApiException(int status, String code) {
        this(status, code, null);
    }

    ApiException(int status, String code, String turnId) {
        super(code);
        this.status = status;
        this.code = code;
        this.turnId = turnId;
    }
}

@RestControllerAdvice
class ApiErrors {
    private final io.micrometer.core.instrument.MeterRegistry metrics;

    ApiErrors(io.micrometer.core.instrument.MeterRegistry metrics) {
        this.metrics = metrics;
    }
    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, String>> error(ApiException exception) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("code", exception.code);
        if (exception.status == 409) { metrics.counter("companion.conflicts", "code", exception.code).increment(); }
        if (exception.turnId != null) {
            body.put("turnId", exception.turnId);
        }
        var response = ResponseEntity.status(exception.status);
        if ("agent_busy".equals(exception.code)) response.header("Retry-After", "2");
        return response.body(body);
    }

    @ExceptionHandler(org.springframework.dao.DataAccessResourceFailureException.class)
    ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(503).body(Map.of("code", "storage_unavailable"));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<Map<String, String>> invalid() {
        return ResponseEntity.badRequest().body(Map.of("code", "invalid_request"));
    }
}
