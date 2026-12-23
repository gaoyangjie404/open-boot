package com.open.origin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Counts failed logins per tenant and username and locks the combination for a while after repeated failures. */
@Service
public class LoginGuard {
    static final int MAX_FAILURES = 5;
    static final long WINDOW_MS = 10 * 60 * 1000;
    static final long LOCK_MS = 10 * 60 * 1000;
    private final JdbcTemplate jdbc;

    public LoginGuard(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void assertNotLocked(String tenant, String username) {
        Long until = jdbc.queryForList("SELECT locked_until FROM sys_login_guard WHERE tenant_id=? AND username=?",
                Long.class, tenant, username).stream().findFirst().orElse(0L);
        long remaining = until - System.currentTimeMillis();
        if (remaining > 0)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "登录失败次数过多，请 " + Math.max(1, (remaining + 999) / 1000) + " 秒后重试");
    }

    public void failed(String tenant, String username) {
        long now = System.currentTimeMillis();
        long since = now - WINDOW_MS;
        try {
            List<long[]> rows = jdbc.query("SELECT fail_count, locked_until, updated_at FROM sys_login_guard WHERE tenant_id=? AND username=?",
                    (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)}, tenant, username);
            if (rows.isEmpty()) {
                jdbc.update("INSERT INTO sys_login_guard (tenant_id, username, fail_count, locked_until, updated_at) VALUES (?, ?, 1, 0, ?)",
                        tenant, username, now);
            } else {
                long failCount = rows.getFirst()[0];
                long updatedAt = rows.getFirst()[2];
                long newFailCount = updatedAt > since ? failCount + 1 : 1;
                long lockedUntil = (updatedAt > since && newFailCount >= MAX_FAILURES) ? now + LOCK_MS : rows.getFirst()[1];
                jdbc.update("UPDATE sys_login_guard SET fail_count=?, locked_until=?, updated_at=? WHERE tenant_id=? AND username=?",
                        newFailCount, lockedUntil, now, tenant, username);
            }
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(LoginGuard.class).warn("Login guard unavailable tenant={} reason={}", tenant, failure.getMessage());
        }
    }

    public void clear(String tenant, String username) {
        jdbc.update("DELETE FROM sys_login_guard WHERE tenant_id=? AND username=?", tenant, username);
    }
}
