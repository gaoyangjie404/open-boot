package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class AuditTrail implements HandlerInterceptor, WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(AuditTrail.class);
    private static final String ATTR = AuditTrail.class.getName();
    private final JdbcTemplate jdbc;

    private static class Event {
        final String id = UUID.randomUUID().toString();
        final long start = System.nanoTime();
        final Audited audit;
        String tenant;
        Long actorId;
        String username;

        Event(Audited audit) { this.audit = audit; }
    }

    public AuditTrail(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        Audited audit = method.getMethodAnnotation(Audited.class);
        if (audit == null) return true;
        // Anonymous traffic is not recorded for operation audits: anyone could grow the audit
        // table without credentials, and such rows are invisible to every tenant's audit view.
        if (!audit.login()) {
            try {
                if (StpUtil.getLoginIdDefaultNull() == null) return true;
            } catch (RuntimeException ignored) {
                return true;
            }
        }
        Event event = new Event(audit);
        request.setAttribute(ATTR, event);
        response.setHeader("X-Request-Id", event.id);
        response.setHeader("Cache-Control", "no-store");
        if (!audit.login()) {
            try {
                Object id = StpUtil.getLoginIdDefaultNull();
                if (id != null) {
                    jdbc.query("SELECT id, tenant_id, username FROM sys_user WHERE id = ?", rs -> {
                        event.actorId = rs.getLong(1);
                        event.tenant = rs.getString(2);
                        event.username = rs.getString(3);
                    }, Long.valueOf(id.toString()));
                }
            } catch (RuntimeException ignored) {
                log.warn("Audit identity unavailable requestId={}", event.id);
            }
        }
        return true;
    }

    // Only a database-resolved tenant may own a failed login attempt.
    static void loginAttempt(HttpServletRequest request, Account account, String tenant) {
        Event event = (Event) request.getAttribute(ATTR);
        if (event == null) return;
        event.tenant = tenant;
        if (account != null) {
            event.actorId = account.id;
            event.username = account.username;
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception failure) {
        Event e = (Event) request.getAttribute(ATTR);
        if (e == null) return;
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        if (route.startsWith("/api/system/organization/") &&
                request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof java.util.Map<?, ?> org) {
            if (org.get("kind") instanceof String kind && kind.matches("roles|menus|departments|jobs"))
                route = route.replace("{kind}", kind);
            if (org.get("code") instanceof String code && code.matches("[A-Za-z0-9_-]{1,24}"))
                route = route.replace("{code}", code);
        }
        if ((route.startsWith("/api/system/users/{id}") || route.startsWith("/api/system/online/{id}"))
                && request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof java.util.Map<?, ?> path
                && path.get("id") instanceof String id && id.matches("[0-9]{1,19}"))
            route = route.replace("{id}", id);
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof java.util.Map<?, ?> vars
                && ("logins".equals(vars.get("category")) || "operations".equals(vars.get("category"))))
            route = route.replace("{category}", vars.get("category").toString());
        int status = failure != null && response.getStatus() < 400 ? 500 : response.getStatus();
        String ua = String.valueOf(request.getHeader("User-Agent"));
        String browser = ua.contains("Edg/") ? "Edge" : ua.contains("Firefox/") ? "Firefox"
                : ua.contains("Chrome/") ? "Chrome" : ua.contains("Safari/") ? "Safari" : "其他";
        String os = ua.contains("Windows") ? "Windows" : ua.contains("Android") ? "Android"
                : ua.contains("iPhone") || ua.contains("iPad") ? "iOS" : ua.contains("Macintosh") ? "macOS"
                : ua.contains("Linux") ? "Linux" : "其他";
        try {
            jdbc.update("""
                INSERT INTO sys_audit_event (tenant_id, actor_id, username, category, action_name,
                    http_method, route, http_status, peer_ip, browser_name, os_name, duration_ms, occurred_ms, request_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, e.tenant, e.actorId, e.username, e.audit.login() ? "logins" : "operations",
                e.audit.value(), request.getMethod(), route,
                status, request.getRemoteAddr(), browser, os, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - e.start),
                System.currentTimeMillis(), e.id);
        } catch (RuntimeException ignored) {
            // Logging failures must not change an already issued session or replay an operation.
            log.error("Audit persistence failed requestId={} status={}", e.id, status);
        }
    }
}
