package com.open.origin;

import cn.dev33.satoken.exception.NotLoginException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;
import java.util.UUID;

@RestControllerAdvice
public class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    // The content type is set explicitly so clients asking for text/event-stream still get JSON,
    // otherwise content negotiation turns the error into an empty 406.
    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", message));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            HandlerMethodValidationException.class, MissingServletRequestPartException.class})
    public ResponseEntity<?> invalidInput() {
        return body(HttpStatus.BAD_REQUEST, "请检查必填项和输入格式");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> uploadTooLarge() {
        return body(HttpStatus.BAD_REQUEST, "上传文件超过大小限制");
    }

    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<?> unauthorized() {
        return body(HttpStatus.UNAUTHORIZED, "请重新登录");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<?> methodNotSupported() {
        return body(HttpStatus.METHOD_NOT_ALLOWED, "请求方法不支持");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<?> unsupportedMediaType() {
        return body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请求内容类型不支持");
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<?> unacceptableMediaType() {
        return body(HttpStatus.NOT_ACCEPTABLE, "请求的响应类型不支持");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<?> notFound() {
        return body(HttpStatus.NOT_FOUND, "资源不存在");
    }

    @ExceptionHandler({DataIntegrityViolationException.class, PessimisticLockingFailureException.class})
    public ResponseEntity<?> conflict() {
        return body(HttpStatus.CONFLICT, "数据冲突或正在被其他操作处理，请刷新后重试");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> denied(ResponseStatusException ex) {
        int status = ex.getStatusCode().value();
        String reason = ex.getReason();
        if (reason == null || reason.isBlank()) {
            reason = status == 400 ? "请求参数错误" : status == 401 ? "请重新登录" : status == 403 ? "当前角色无此权限"
                    : status == 404 ? "资源不存在" : status == 409 ? "操作冲突，请刷新后重试" : "请求失败";
        }
        return body(HttpStatus.valueOf(status), reason);
    }

    // Never exposes the exception text or stack; the id correlates with the server log.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpected(HttpServletRequest request, HttpServletResponse response, Exception ex) {
        String requestId = response.getHeader("X-Request-Id");
        if (requestId == null) {
            requestId = UUID.randomUUID().toString();
            response.setHeader("X-Request-Id", requestId);
        }
        log.error("Unhandled request failure requestId={} method={} uri={}", requestId, request.getMethod(),
                request.getRequestURI(), ex);
        if (response.isCommitted()) return null;
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "服务处理失败，请稍后再试");
    }
}
