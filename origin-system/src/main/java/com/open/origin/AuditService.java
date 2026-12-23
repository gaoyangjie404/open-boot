package com.open.origin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Service
public class AuditService {
    private final JdbcTemplate jdbc;
    private final AccessService access;

    public AuditService(JdbcTemplate jdbc, AccessService access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Filter(String username, String ip, String action, String result, String requestId,
                         Long from, Long until, Long snapshot, Integer page, Integer size) {}

    public record Entry(String id, String actorId, String username, String action, String method, String route,
                        int status, String ip, String browser, String os, long duration, long time, String requestId) {}

    public record Page(List<Entry> items, long total, long failures, String snapshot) {}

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请检查日志类型、筛选条件和分页范围");
    }

    public Page search(String category, Filter f, boolean export) {
        if (!List.of("logins", "operations").contains(category)) throw invalid();
        String tenant = access.require(category, export).tenantId;
        int page = f.page == null ? 1 : f.page;
        int size = f.size == null ? 10 : f.size;
        if (page < 1 || size < 1 || size > 100 || (f.snapshot != null && f.snapshot < 0)
                || (f.from != null && f.until != null && f.from >= f.until)) throw invalid();

        var sql = new StringBuilder(" FROM sys_audit_event WHERE tenant_id = ? AND category = ?");
        var args = new ArrayList<Object>(List.of(tenant, category));
        contains(sql, args, "username", f.username, 50);
        contains(sql, args, "peer_ip", f.ip, 64);
        contains(sql, args, "action_name", f.action, 48);
        contains(sql, args, "request_id", f.requestId, 36);
        if (f.result != null && !f.result.isBlank()) {
            sql.append(switch (f.result) {
                case "success" -> " AND http_status < 400";
                case "failure" -> " AND http_status >= 400";
                default -> throw invalid();
            });
        }
        if (f.from != null) { sql.append(" AND occurred_ms >= ?"); args.add(f.from); }
        if (f.until != null) { sql.append(" AND occurred_ms < ?"); args.add(f.until); }
        if (f.snapshot != null) { sql.append(" AND id <= ?"); args.add(f.snapshot); }

        // Keep audit reads from shifting the next page of the same search.
        var counts = jdbc.queryForMap("SELECT COUNT(*) AS hits, COUNT(CASE WHEN http_status >= 400 THEN 1 END) AS failures, "
                + "COALESCE(MAX(id), 0) AS last_id" + sql, args.toArray());
        long total = ((Number) counts.get("hits")).longValue();
        long failed = ((Number) counts.get("failures")).longValue();
        long snapshot = ((Number) counts.get("last_id")).longValue();
        if (export && total > 5000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "导出最多 5000 条，请缩小筛选范围");
        sql.append(" AND id <= ? ORDER BY occurred_ms DESC, id DESC LIMIT ? OFFSET ?");
        args.add(snapshot);
        args.add(export ? 5000 : size);
        args.add(export ? 0L : (page - 1L) * size);
        var rows = jdbc.query("SELECT id, actor_id, username, action_name, http_method, route, http_status, "
                + "peer_ip, browser_name, os_name, duration_ms, occurred_ms, request_id" + sql,
                (rs, i) -> new Entry(rs.getString("id"), rs.getString("actor_id"), rs.getString("username"),
                        rs.getString("action_name"), rs.getString("http_method"), rs.getString("route"),
                        rs.getInt("http_status"), rs.getString("peer_ip"), rs.getString("browser_name"),
                        rs.getString("os_name"), rs.getLong("duration_ms"), rs.getLong("occurred_ms"),
                        rs.getString("request_id")), args.toArray());
        return new Page(rows, total, failed, String.valueOf(snapshot));
    }

    private static void contains(StringBuilder sql, List<Object> args, String column, String value, int limit) {
        if (value == null || value.isBlank()) return;
        if (value.length() > limit) throw invalid();
        sql.append(" AND POSITION(? IN ").append(column).append(") > 0");
        args.add(value.strip());
    }
}
