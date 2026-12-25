package com.tomato.live.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
class Errors implements AuthenticationEntryPoint, AccessDeniedHandler {
    private final ObjectMapper json;
    Errors(ObjectMapper json) { this.json = json; }

    private Object body(int code, String message) {
        return Map.of("error", Map.of("code", code, "message", message));
    }

    private void send(HttpServletResponse res, int code, String message) throws IOException {
        res.setStatus(code);
        res.setContentType("application/json");
        json.writeValue(res.getOutputStream(), body(code, message));
    }

    public void commence(HttpServletRequest req, HttpServletResponse res, AuthenticationException ex)
            throws IOException {
        res.setHeader("WWW-Authenticate", "Bearer");
        send(res, 401, "Missing or invalid token");
    }

    public void handle(HttpServletRequest req, HttpServletResponse res, AccessDeniedException ex)
            throws IOException {
        send(res, 403, "Access denied");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> failure(Exception ex) {
        int code = ex instanceof ErrorResponse e ? e.getStatusCode().value() : 500;
        String message = code >= 500 ? "Internal server error" : "Invalid request";
        if (ex instanceof ResponseStatusException e && e.getReason() != null) message = e.getReason();
        return ResponseEntity.status(code).body(body(code, message));
    }
}
