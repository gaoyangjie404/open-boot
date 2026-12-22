package com.open.origin;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 看板汇总：一次请求聚合用户、租户、审计、监控、AI 与通知数据。
 * 无权限的分区返回 null，缺失的 AI 表按 0 处理，避免单点失败拖垮整个看板。
 */
@Service
public class DashboardService {
    private final AccountMapper accounts;
    private final AccessService access;
    private final JdbcTemplate jdbc;
    private final MonitorService monitor;

    public DashboardService(AccountMapper accounts, AccessService access, JdbcTemplate jdbc,
                            MonitorService monitor) {
        this.accounts = accounts;
        this.access = access;
        this.jdbc = jdbc;
        this.monitor = monitor;
    }

    public record Notice(String id, String title, String type, String severity, String publishedAt) {}
    public record Dashboard(Long users, Long admins, Long members, long tenants,
                            long loginToday, long loginFailuresToday,
                            MonitorService.Services services, MonitorService.Cache cache,
                            long pendingSupport, long knowledge, List<Notice> recentNotices) {}

    public Dashboard load() {
        var actor = accounts.requireActor();
        Long[] users = userCounts(actor);
        long tenants = tenantTotal(actor);
        long[] logins = loginSummary(actor);
        long[] ai = aiSummary(actor);
        List<Notice> notices = recentNotices(actor);
        return new Dashboard(users[0], users[1], users[2], tenants, logins[0], logins[1],
                optionalServices(), optionalCache(), ai[0], ai[1], notices);
    }

    private Long[] userCounts(Account actor) {
        if (!access.can("users", false)) return new Long[]{null, null, null};
        var query = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Account>()
                .select("role_code").eq("tenant_id", actor.tenantId).eq("deleted", false);
        access.limitUsers(query, actor);
        long total = 0, admins = 0;
        for (var role : accounts.selectObjs(query)) {
            total++;
            if ("ADMIN".equals(role)) admins++;
        }
        return new Long[]{total, admins, total - admins};
    }

    private long tenantTotal(Account actor) {
        if (!access.can("tenants", false)) return 1;
        return jdbc.queryForObject("SELECT COUNT(*) FROM sys_tenant WHERE tenant_id=? OR (?=TRUE AND managed_by=?)",
                Long.class, actor.tenantId, Boolean.TRUE.equals(actor.tenantManager), actor.id);
    }

    private long[] loginSummary(Account actor) {
        if (!access.can("logins", false)) return new long[]{0, 0};
        long startOfDay = Instant.now().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        var rows = jdbc.queryForMap("""
                SELECT COUNT(*) AS hits, COUNT(CASE WHEN http_status >= 400 THEN 1 END) AS failures
                FROM sys_audit_event WHERE tenant_id=? AND category='logins' AND occurred_ms >= ?
                """, actor.tenantId, startOfDay);
        return new long[]{((Number) rows.get("hits")).longValue(),
                ((Number) rows.get("failures")).longValue()};
    }

    private MonitorService.Services optionalServices() {
        if (!access.can("services", false)) return null;
        try {
            return monitor.services();
        } catch (ResponseStatusException missing) {
            return null;
        }
    }

    private MonitorService.Cache optionalCache() {
        if (!access.can("cache", false)) return null;
        try {
            return monitor.cache();
        } catch (ResponseStatusException missing) {
            return null;
        }
    }

    private long[] aiSummary(Account actor) {
        try {
            long pending = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai_conversation WHERE tenant_id=? AND status='QUEUED'",
                    Long.class, actor.tenantId);
            long knowledge = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai_knowledge WHERE tenant_id=? AND deleted=FALSE",
                    Long.class, actor.tenantId);
            return new long[]{pending, knowledge};
        } catch (DataAccessException tablesMissing) {
            return new long[]{0, 0};
        }
    }

    private List<Notice> recentNotices(Account actor) {
        return jdbc.query("""
                SELECT n.id,n.title,n.notice_type,n.severity,n.published_at
                FROM sys_notice n JOIN sys_notice_recipient r
                  ON r.tenant_id=n.tenant_id AND r.notice_id=n.id
                WHERE n.tenant_id=? AND n.status='PUBLISHED' AND r.user_id=?
                ORDER BY n.published_at DESC, n.id DESC LIMIT 5
                """, (rs, i) -> new Notice(Long.toString(rs.getLong(1)), rs.getString(2),
                        rs.getString(3), rs.getString(4),
                        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                                .withZone(ZoneId.systemDefault())
                                .format(rs.getTimestamp(5).toInstant())), actor.tenantId, actor.id);
    }
}
