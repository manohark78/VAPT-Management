package com.company.vapt.common.exception;

import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.common.logging.SanitizedLogException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import com.company.vapt.ingestion.storage.StorageException;

import java.util.ArrayList;
import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(VaptException.class)
    public ResponseEntity<ApiResponse<Void>> handleVaptException(VaptException ex) {
        String correlationId = getCorrelationId();
        log.warn("Business exception: code={} correlationId={}", ex.getErrorCode(), correlationId);
        ApiError error = ApiError.of(ex.getErrorCode(), ex.getMessage(), correlationId);
        return ResponseEntity.status(ex.getStatus()).body(ApiResponse.error(error, correlationId));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException ex) {
        String correlationId = getCorrelationId();
        List<String> details = new ArrayList<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.add(fieldError.getField() + ": " + fieldError.getDefaultMessage());
        }
        log.warn("Validation error on request: correlationId={} errorCount={}", correlationId, details.size());
        ApiError error = ApiError.of("VALIDATION_ERROR", "Input validation failed", correlationId, details);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(error, correlationId));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException ex) {
        String correlationId = getCorrelationId();
        log.warn("Access denied: correlationId={}", correlationId);
        ApiError error = ApiError.of("ACCESS_DENIED", "You do not have permission to perform this action", correlationId);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(error, correlationId));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex) {
        String correlationId = getCorrelationId();
        log.warn("File upload size exceeded: correlationId={}", correlationId);
        ApiError error = ApiError.of("FILE_TOO_LARGE", "Uploaded file exceeds the maximum allowed size", correlationId);
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.error(error, correlationId));
    }

    @ExceptionHandler(StorageException.class)
    public ResponseEntity<ApiResponse<Void>> handleStorageFailure(StorageException ex) {
        log.error("Persistent storage operation failed: correlationId={} errorType={}", getCorrelationId(), ex.getClass().getSimpleName());
        return error(HttpStatus.INSUFFICIENT_STORAGE, "STORAGE_UNAVAILABLE",
                "The file could not be stored because persistent storage is unavailable. Try again later or contact an administrator.");
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingRequestHeaderException.class,
            MissingServletRequestPartException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformedRequest(Exception ex) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request parameters or JSON are invalid");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "This request method is not supported");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "This content type is not supported");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Void>> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) status = HttpStatus.INTERNAL_SERVER_ERROR;
        String code = status.name();
        String message = ex.getReason();
        if (message == null || message.isBlank()) message = status.getReasonPhrase();
        return error(status, code, message);
    }

    @ExceptionHandler({DataIntegrityViolationException.class, OptimisticLockingFailureException.class})
    public ResponseEntity<ApiResponse<Void>> handleWriteConflict(Exception ex) {
        log.warn("Concurrent or duplicate write rejected: correlationId={} errorType={}", getCorrelationId(), ex.getClass().getSimpleName());
        return error(HttpStatus.CONFLICT, "WRITE_CONFLICT", "The record changed or a duplicate request was submitted. Reload and try again.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericException(Exception ex) {
        String correlationId = getCorrelationId();
        log.error("Unhandled internal exception: correlationId={} errorType={}", correlationId,
                ex.getClass().getSimpleName(), SanitizedLogException.from(ex));
        ApiError error = ApiError.of("INTERNAL_SERVER_ERROR", "An unexpected error occurred. Reference correlation ID: " + correlationId, correlationId);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiResponse.error(error, correlationId));
    }

    private String getCorrelationId() {
        String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "unknown";
    }

    private ResponseEntity<ApiResponse<Void>> error(HttpStatus status, String code, String message) {
        String correlationId = getCorrelationId();
        ApiError error = ApiError.of(code, message, correlationId);
        return ResponseEntity.status(status).body(ApiResponse.error(error, correlationId));
    }
}

