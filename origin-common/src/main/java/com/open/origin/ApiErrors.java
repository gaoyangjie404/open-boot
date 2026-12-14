package com.open.origin;

import cn.dev33.satoken.exception.NotLoginException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("message", "请重新登录"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> denied(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", ex.getReason()));
    }
}
