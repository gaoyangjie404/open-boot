package com.open.origin;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tenant-scoped scheduled jobs with Quartz triggers and per-run execution logs. */
@Service
public class JobService {
    /** Jobs with built-in demo logic; new jobs log execution without side effects until handlers are wired. */
    private static final Set<String> DEMO_TASKS = Set.of("sync-demo");
    private static final int MAX_NAME = 120;
    private static final int MAX_MESSAGE = 500;

    private final JdbcTemplate db;
    private final AccessService access;
    private final Scheduler scheduler;

    public JobService(JdbcTemplate db, AccessService access, Scheduler scheduler) {
        this.db = db;
        this.access = access;
        this.scheduler = scheduler;
    }

    public record Job(long id, String name, String cronExpr, boolean enabled, String status,
                      String lastRunAt, String lastRunStatus, String nextRunAt, int revision) {}
    public record JobPage(List<Job> items, long total) {}
    public record LogItem(long id, long jobId, String status, String message, String startedAt, String finishedAt) {}
    public record LogPage(List<LogItem> items, long total) {}
    public record Save(String name, String cronExpr, Boolean enabled) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在或无权查看");
    }

    public record StoredJob(long id, String tenant, String cron, boolean enabled) {}

    @PostConstruct
    public void recover() {
        var jobs = db.query("SELECT id, tenant_id, cron_expr, enabled FROM sys_scheduled_job", (rs, i) ->
                new StoredJob(rs.getLong("id"), rs.getString("tenant_id"), rs.getString("cron_expr"), rs.getBoolean("enabled")));
        for (StoredJob row : jobs) reschedule(row.id(), row.tenant(), row.cron(), row.enabled());
    }

    @PreDestroy
    public void shutdown() {
        try {
            scheduler.standby();
        } catch (SchedulerException ignored) {
            // The JVM is going away anyway; the in-memory store keeps no state worth waiting for.
        }
    }

    public JobPage page(int page, int size, String keyword) {
        Account actor = access.require("tasks", false);
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw bad("分页参数无效");
        String term = keyword == null ? "" : keyword.strip();
        if (term.length() > 60) term = "";
        String where = " WHERE j.tenant_id=?" + (term.isBlank() ? "" : " AND (j.name LIKE ? OR j.cron_expr LIKE ?)");
        var args = new ArrayList<Object>();
        args.add(actor.tenantId);
        if (!term.isBlank()) { args.add("%" + term + "%"); args.add("%" + term + "%"); }
        var countArgs = args.size() == 1 ? new Object[]{actor.tenantId} : args.subList(0, args.size() - 2).toArray();
        args.add(size);
        args.add((long) (page - 1) * size);
        var items = db.query("SELECT j.id,j.name,j.cron_expr,j.enabled,j.status,CAST(j.last_run_at AS CHAR),j.last_run_status,"
                        + "CAST(j.next_run_at AS CHAR),j.revision FROM sys_scheduled_job j " + where
                        + " ORDER BY j.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new Job(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9)), args.toArray());
        var total = db.queryForObject("SELECT COUNT(*) FROM sys_scheduled_job j " + where, Long.class, countArgs);
        return new JobPage(items, total);
    }

    @Transactional
    public long save(long id, Save input, int revision) {
        Account actor = access.require("tasks", true);
        String name = input.name() == null ? "" : input.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME) throw bad("任务名称不能为空且最长 120 字符");
        String cron = input.cronExpr() == null ? "" : input.cronExpr().strip();
        validateCron(cron);
        boolean enabled = input.enabled() == null || input.enabled();
        if (id > 0) {
            Job current = requireJob(id, actor.tenantId);
            if (current.revision() != revision)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "任务已被他人修改，请刷新后重试");
            if (db.update("UPDATE sys_scheduled_job SET name=?,cron_expr=?,enabled=?,revision=revision+1 WHERE id=? AND tenant_id=? AND revision=?",
                    name, cron, enabled, id, actor.tenantId, revision) != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "任务已被他人修改，请刷新后重试");
        } else {
            KeyHolder key = new GeneratedKeyHolder();
            db.update(connection -> {
                var statement = connection.prepareStatement(
                        "INSERT INTO sys_scheduled_job(tenant_id,name,cron_expr,enabled,creator_id) VALUES (?,?,?,?,?)",
                        new String[]{"id"});
                statement.setString(1, actor.tenantId); statement.setString(2, name);
                statement.setString(3, cron); statement.setBoolean(4, enabled); statement.setLong(5, actor.id);
                return statement;
            }, key);
            Number generated = key.getKey();
            if (generated == null) throw new IllegalStateException("无法生成任务编号");
            id = generated.longValue();
        }
        reschedule(id, actor.tenantId, cron, enabled);
        return id;
    }

    @Transactional
    public void setEnabled(long id, boolean enabled) {
        Account actor = access.require("tasks", true);
        Job current = requireJob(id, actor.tenantId);
        db.update("UPDATE sys_scheduled_job SET enabled=?,revision=revision+1 WHERE id=? AND tenant_id=?", enabled, id, actor.tenantId);
        reschedule(id, actor.tenantId, current.cronExpr(), enabled);
    }

    @Transactional
    public void delete(long id, int revision) {
        Account actor = access.require("tasks", true);
        Job current = requireJob(id, actor.tenantId);
        if (current.revision() != revision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "任务已被他人修改，请刷新后重试");
        db.update("DELETE FROM sys_scheduled_job WHERE id=? AND tenant_id=?", id, actor.tenantId);
        db.update("DELETE FROM sys_scheduled_job_log WHERE job_id=?", id);
        try {
            scheduler.deleteJob(jobKey(id));
        } catch (SchedulerException ignored) {
            // The row is gone; a leftover in-memory trigger is harmless.
        }
    }

    public void runNow(long id) {
        Account actor = access.require("tasks", true);
        Job current = requireJob(id, actor.tenantId);
        try {
            scheduler.addJob(JobBuilder.newJob(ScheduledJob.class).withIdentity(jobKey(id))
                    .usingJobData("jobId", id).usingJobData("runNow", true).storeDurably().build(), true);
            scheduler.triggerJob(jobKey(id), new JobDataMap(Map.of("jobId", id, "runNow", true)));
        } catch (SchedulerException e) {
            throw bad("任务触发失败，请稍后重试");
        }
    }

    public LogPage logs(long jobId, int page, int size) {
        Account actor = access.require("tasks", false);
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw bad("分页参数无效");
        requireJob(jobId, actor.tenantId);
        var items = db.query("SELECT id,job_id,status,message,CAST(started_at AS CHAR),CAST(finished_at AS CHAR)"
                        + " FROM sys_scheduled_job_log WHERE job_id=? ORDER BY id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new LogItem(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)), jobId, size, (long) (page - 1) * size);
        var total = db.queryForObject("SELECT COUNT(*) FROM sys_scheduled_job_log WHERE job_id=?", Long.class, jobId);
        return new LogPage(items, total);
    }

    /** Runs one execution; status and messages are always recorded. */
    public void execute(long id, boolean manual) {
        var rows = db.query("SELECT tenant_id,name FROM sys_scheduled_job WHERE id=?", (rs, i) ->
                new Object[]{rs.getString("tenant_id"), rs.getString("name")}, id);
        if (rows.isEmpty()) return;
        String tenant = (String) rows.get(0)[0];
        String name = (String) rows.get(0)[1];
        Timestamp started = Timestamp.valueOf(LocalDateTime.now());
        String status = "SUCCESS";
        String message = "";
        try {
            if (DEMO_TASKS.contains(name)) Thread.sleep(80);
        } catch (Exception e) {
            status = "FAIL";
            message = truncate(e.getMessage() == null ? "执行失败" : e.getMessage());
        }
        Timestamp finished = Timestamp.valueOf(LocalDateTime.now());
        db.update("INSERT INTO sys_scheduled_job_log(tenant_id,job_id,status,message,started_at,finished_at) VALUES (?,?,?,?,?,?)",
                tenant, id, status, message, started, finished);
        db.update("UPDATE sys_scheduled_job SET last_run_at=?,last_run_status=? WHERE id=?", started, status, id);
    }

    public void recordUnloggedFailure(long id, RuntimeException e) {
        try {
            var rows = db.query("SELECT tenant_id FROM sys_scheduled_job WHERE id=?", (rs, i) -> rs.getString(1), id);
            if (rows.isEmpty()) return;
            db.update("INSERT INTO sys_scheduled_job_log(tenant_id,job_id,status,message,started_at,finished_at)"
                            + " VALUES (?,?,?,?,?,?)",
                    rows.get(0), id, "FAIL", truncate(e.getMessage() == null ? "执行失败" : e.getMessage()),
                    Timestamp.valueOf(LocalDateTime.now()), Timestamp.valueOf(LocalDateTime.now()));
        } catch (RuntimeException ignored) {
            // Nothing else can be done from inside the scheduler thread.
        }
    }

    private Job requireJob(long id, String tenant) {
        var rows = db.query("SELECT id,name,cron_expr,enabled,status,CAST(last_run_at AS CHAR),last_run_status,"
                        + "CAST(next_run_at AS CHAR),revision FROM sys_scheduled_job WHERE id=? AND tenant_id=?",
                (rs, i) -> new Job(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9)), id, tenant);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    private void reschedule(long id, String tenant, String cron, boolean enabled) {
        try {
            scheduler.deleteJob(jobKey(id));
            if (!enabled) {
                db.update("UPDATE sys_scheduled_job SET next_run_at=NULL WHERE id=?", id);
                return;
            }
            var trigger = TriggerBuilder.newTrigger().withIdentity(triggerKey(id))
                    .withSchedule(CronScheduleBuilder.cronSchedule(cron)
                            .withMisfireHandlingInstructionDoNothing())
                    .build();
            scheduler.scheduleJob(JobBuilder.newJob(ScheduledJob.class).withIdentity(jobKey(id))
                    .usingJobData("jobId", id).storeDurably().build(), trigger);
            db.update("UPDATE sys_scheduled_job SET next_run_at=? WHERE id=?", new Timestamp(
                    trigger.getNextFireTime().getTime()), id);
        } catch (SchedulerException e) {
            throw new IllegalStateException("任务调度失败，请检查 Cron 表达式", e);
        }
    }

    private static void validateCron(String expr) {
        if (expr.isBlank() || expr.length() > 64) throw bad("Cron 表达式不能为空且最长 64 字符");
        try {
            CronExpression.validateExpression(expr);
        } catch (java.text.ParseException e) {
            throw bad("Cron 表达式无效");
        }
    }

    private static String truncate(String message) {
        return message.length() <= MAX_MESSAGE ? message : message.substring(0, MAX_MESSAGE);
    }

    private static JobKey jobKey(long id) {
        return JobKey.jobKey("job-" + id, "origin-jobs");
    }

    private static TriggerKey triggerKey(long id) {
        return TriggerKey.triggerKey("trigger-" + id, "origin-jobs");
    }
}
