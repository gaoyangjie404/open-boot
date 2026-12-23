package com.open.origin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/** Tenant-scoped alert rules over sampled metrics; breaches publish system notices and stay FIRING until recovery. */
@Service
public class AlertService {
    private static final Set<String> METRICS = Set.of("heap-used-percent", "cpu-load", "system-memory-used-percent",
            "mysql-up", "redis-up", "pool-waiting");
    private static final Set<String> OPERATORS = Set.of("gt", "gte", "lt", "lte", "eq");
    private static final Set<String> SEVERITIES = Set.of("NORMAL", "WARNING", "CRITICAL");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate db;
    private final AccessService access;
    private final AccountMapper accounts;
    private final MonitorService monitor;
    private final NoticeService notices;

    public AlertService(JdbcTemplate db, AccessService access, AccountMapper accounts, MonitorService monitor, NoticeService notices) {
        this.db = db;
        this.access = access;
        this.accounts = accounts;
        this.monitor = monitor;
        this.notices = notices;
    }

    public record Rule(long id, String tenantId, String name, String metric, String operator, double threshold,
                       String severity, boolean enabled, int revision) {}
    public record RulePage(List<Rule> items, long total) {}
    public record Save(String name, String metric, String operator, double threshold, String severity, Boolean enabled) {}
    public record Event(long id, String tenantId, long ruleId, String ruleName, String metric, String severity,
                       String message, String status, String firedAt, String resolvedAt) {}
    public record EventPage(List<Event> items, long total) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "告警规则不存在或无权查看");
    }
    private static long offset(int page, int size) {
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw bad("分页参数无效");
        return (long) (page - 1) * size;
    }

    public RulePage page(int page, int size, String keyword) {
        access.require("alerts", false);
        long offset = offset(page, size);
        String where = "WHERE tenant_id=?";
        var args = new java.util.ArrayList<Object>(); args.add(actorTenant());
        if (keyword != null && !keyword.isBlank()) { args.add("%" + keyword.strip() + "%"); where += " AND name LIKE ?"; }
        args.add(size); args.add(offset);
        var countArgs = args.subList(0, args.size() - 2).toArray();
        return new RulePage(db.query("SELECT id,tenant_id,name,metric,operator,threshold,severity,enabled,revision "
                + "FROM sys_alert_rule " + where + " ORDER BY id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new Rule(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getDouble(6), rs.getString(7), rs.getBoolean(8), rs.getInt(9)), args.toArray()),
                db.queryForObject("SELECT COUNT(*) FROM sys_alert_rule " + where, Long.class, countArgs));
    }

    public Rule get(long id) {
        access.require("alerts", false);
        return one(id);
    }

    @Transactional
    public long create(Save save) {
        access.require("alerts", true);
        validate(save);
        if (db.queryForObject("SELECT COUNT(*) FROM sys_alert_rule WHERE tenant_id=? AND name=?", Integer.class,
                actorTenant(), save.name()) > 0) throw bad("规则名称已存在");
        db.update("INSERT INTO sys_alert_rule(tenant_id,name,metric,operator,threshold,severity,enabled) "
                + "VALUES (?,?,?,?,?,?,?)", actorTenant(), save.name(), save.metric(), save.operator(),
                save.threshold(), save.severity(), save.enabled() == null || save.enabled());
        Long generated = db.queryForObject("SELECT id FROM sys_alert_rule WHERE tenant_id=? AND name=?",
                Long.class, actorTenant(), save.name());
        if (generated == null) throw new IllegalStateException("无法生成规则编号");
        return generated;
    }

    @Transactional
    public void update(long id, int revision, Save save) {
        access.require("alerts", true);
        validate(save);
        Rule current = one(id);
        if (current.revision != revision) throw new ResponseStatusException(HttpStatus.CONFLICT, "规则已被修改，请刷新后重试");
        if (db.update("UPDATE sys_alert_rule SET name=?,metric=?,operator=?,threshold=?,severity=?,enabled=?,revision=revision+1 "
                + "WHERE tenant_id=? AND id=? AND revision=?", save.name(), save.metric(), save.operator(), save.threshold(),
                save.severity(), save.enabled() == null || save.enabled(), actorTenant(), id, revision) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "规则已被修改，请刷新后重试");
    }

    @Transactional
    public void delete(long id, int revision) {
        access.require("alerts", true);
        Rule current = one(id);
        if (current.revision != revision) throw new ResponseStatusException(HttpStatus.CONFLICT, "规则已被修改，请刷新后重试");
        db.update("DELETE FROM sys_alert_event WHERE rule_id=?", id);
        db.update("DELETE FROM sys_alert_rule WHERE tenant_id=? AND id=? AND revision=?", actorTenant(), id, revision);
    }

    public EventPage events(int page, int size, String status) {
        access.require("alerts", false);
        long offset = offset(page, size);
        String where = "WHERE e.tenant_id=?";
        var args = new java.util.ArrayList<Object>(); args.add(actorTenant());
        if (status != null && !status.isBlank() && Set.of("FIRING", "RESOLVED").contains(status)) { args.add(status); where += " AND e.status=?"; }
        else if (status != null && !status.isBlank()) throw bad("事件状态无效");
        args.add(size); args.add(offset);
        var countArgs = args.subList(0, args.size() - 2).toArray();
        return new EventPage(db.query("SELECT id,tenant_id,rule_id,rule_name,metric,severity,message,status,"
                + "CAST(fired_at AS CHAR),CAST(resolved_at AS CHAR) FROM (SELECT e.*,r.name AS rule_name FROM sys_alert_event e "
                + "JOIN sys_alert_rule r ON r.tenant_id=e.tenant_id AND r.id=e.rule_id) t WHERE t.tenant_id=?"
                + (where.contains("e.status") ? " AND t.status=?" : "")
                + " ORDER BY fired_at DESC,id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new Event(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10)), args.toArray()),
                db.queryForObject("SELECT COUNT(*) FROM sys_alert_event e JOIN sys_alert_rule r ON r.tenant_id=e.tenant_id AND r.id=e.rule_id "
                        + "WHERE e.tenant_id=?" + (where.contains("e.status") ? " AND e.status=?" : ""),
                        Long.class, countArgs[0], where.contains("e.status") ? countArgs[1] : null));
    }

    private Rule one(long id) {
        List<Rule> found = db.query("SELECT id,tenant_id,name,metric,operator,threshold,severity,enabled,revision "
                + "FROM sys_alert_rule WHERE tenant_id=? AND id=?", (rs, i) -> new Rule(rs.getLong(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getDouble(6), rs.getString(7),
                rs.getBoolean(8), rs.getInt(9)), actorTenant(), id);
        if (found.isEmpty()) throw missing();
        return found.get(0);
    }

    private void validate(Save save) {
        if (save.name() == null || save.name().isBlank() || save.name().length() > 120) throw bad("规则名称需为 1 至 120 个字符");
        if (!METRICS.contains(save.metric())) throw bad("监控指标无效");
        if (!OPERATORS.contains(save.operator())) throw bad("比较操作无效");
        if (!SEVERITIES.contains(save.severity())) throw bad("告警级别无效");
        if (save.threshold() < 0) throw bad("阈值不能为负");
    }

    private String actorTenant() {
        return accounts.requireActor().tenantId;
    }

    @Scheduled(fixedDelayString = "${origin.alert.scan-interval-ms:60000}",
            initialDelayString = "${origin.alert.scan-interval-ms:60000}")
    public void scan() {
        for (String tenant : db.queryForList("SELECT DISTINCT tenant_id FROM sys_alert_rule WHERE enabled=TRUE", String.class)) {
            try {
                scanTenant(tenant);
            } catch (Exception e) {
                // One tenant's failure must not stop the others.
            }
        }
    }

    private void scanTenant(String tenant) {
        var live = monitor.liveMetrics();
        var pool = monitor.poolData();
        List<Rule> rules = db.query("SELECT id,name,metric,operator,threshold,severity FROM sys_alert_rule WHERE tenant_id=? AND enabled=TRUE",
                (rs, i) -> new Rule(rs.getLong(1), tenant, rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getDouble(5), rs.getString(6), true, 0), tenant);
        for (Rule rule : rules) {
            double value = metricValue(rule.metric(), live, pool);
            boolean breached = compare(value, rule.operator(), rule.threshold());
            long firing = db.queryForObject("SELECT COUNT(*) FROM sys_alert_event WHERE tenant_id=? AND rule_id=? AND status='FIRING'",
                    Long.class, tenant, rule.id());
            if (breached && firing == 0) fire(tenant, rule, value);
            else if (!breached && firing > 0) db.update("UPDATE sys_alert_event SET status='RESOLVED',resolved_at=CURRENT_TIMESTAMP(3) "
                    + "WHERE tenant_id=? AND rule_id=? AND status='FIRING'", tenant, rule.id());
        }
    }

    private void fire(String tenant, Rule rule, double value) {
        String detail = switch (rule.metric()) {
            case "cpu-load" -> String.format("%.1f%%", value * 100);
            case "mysql-up", "redis-up" -> value > 0 ? "可用" : "不可用";
            default -> String.format("%.1f", value);
        };
        String message = "指标 " + rule.metric() + " 当前值 " + detail + "，阈值 " + rule.threshold()
                + "（" + rule.operator() + "），触发时间 " + LocalDateTime.now().format(TIME);
        db.update("""
                INSERT INTO sys_alert_event(tenant_id,rule_id,metric,severity,message,status)
                VALUES (?,?,?,?,?,'FIRING')
                """, tenant, rule.id(), rule.metric(), rule.severity(), message);
        try {
            notices.publishSystem(tenant, "告警：" + rule.name(), message, rule.severity());
        } catch (Exception e) {
            // The event stays recorded even if the notice delivery fails.
        }
    }

    private static double metricValue(String metric, MonitorService.LiveMetrics live, MonitorService.Pool pool) {
        return switch (metric) {
            case "heap-used-percent" -> live.heapUsedPercent();
            case "cpu-load" -> live.systemCpuLoad();
            case "system-memory-used-percent" -> live.systemMemoryUsedPercent();
            case "mysql-up" -> live.mysqlUp() ? 1 : 0;
            case "redis-up" -> live.redisUp() ? 1 : 0;
            default -> pool.threadsAwaitingConnection();
        };
    }

    private static boolean compare(double value, String operator, double threshold) {
        return switch (operator) {
            case "gt" -> value > threshold;
            case "gte" -> value >= threshold;
            case "lt" -> value < threshold;
            case "lte" -> value <= threshold;
            default -> Math.abs(value - threshold) < 1e-9;
        };
    }
}
