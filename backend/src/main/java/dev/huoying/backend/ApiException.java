package dev.huoying.backend;

import org.springframework.http.HttpStatus;

import java.util.Map;

final class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> details;

    ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    ApiException(HttpStatus status, String code, String message, Map<String, Object> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = Map.copyOf(details);
    }

    HttpStatus status() { return status; }
    String code() { return code; }
    Map<String, Object> details() { return details; }
}
