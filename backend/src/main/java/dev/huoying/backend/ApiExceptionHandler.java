package dev.huoying.backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestControllerAdvice
class ApiExceptionHandler {
    record ErrorBody(int apiVersion, ErrorDetail error) {}
    record ErrorDetail(String code, String message, Map<String, Object> details) {}

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorBody> api(ApiException error) {
        return body(error.status(), error.code(), error.getMessage(), error.details());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> malformed(HttpMessageNotReadableException error) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body is invalid", Map.of());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorBody> typeMismatch(MethodArgumentTypeMismatchException error) {
        return body(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request parameter has an invalid type", Map.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> mediaType(HttpMediaTypeNotSupportedException error) {
        return body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "Content-Type must be application/json", Map.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorBody> method(HttpRequestMethodNotSupportedException error) {
        return body(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "HTTP method is not supported", Map.of());
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    ResponseEntity<ErrorBody> route(NoHandlerFoundException error) {
        return body(HttpStatus.NOT_FOUND, "ROUTE_NOT_FOUND", "Route was not found", Map.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorBody> resource(NoResourceFoundException error) {
        return body(HttpStatus.NOT_FOUND, "ROUTE_NOT_FOUND", "Route was not found", Map.of());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorBody> status(ResponseStatusException error) {
        String code = error.getStatusCode().value() == 404 ? "ROUTE_NOT_FOUND" : "INVALID_REQUEST";
        HttpStatus status = HttpStatus.resolve(error.getStatusCode().value());
        if (status == null) status = HttpStatus.INTERNAL_SERVER_ERROR;
        return body(status, code, error.getReason() == null ? "Request rejected" : error.getReason(), Map.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception error) {
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected server error", Map.of());
    }

    private ResponseEntity<ErrorBody> body(HttpStatus status, String code, String message,
                                           Map<String, Object> details) {
        return ResponseEntity.status(status).body(new ErrorBody(1, new ErrorDetail(code, message, details)));
    }
}
