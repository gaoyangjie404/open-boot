package com.open.origin;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

@Service
public class TenantManagementService {
    private final JdbcTemplate jdbc;
    private final AccessService access;

    public TenantManagementService(JdbcTemplate jdbc, AccessService access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Tenant(String id, String name, long userCount, long enabledUserCount,
                         boolean current, boolean managed, boolean canUpdate, boolean canDelete,
                         String status, Long expiresAt, Integer maxUsers) {}
    public record Page(List<Tenant> items, long total) {}
    public record CreateInput(String tenantId, String tenantName) {}
    public record UpdateInput(String tenantName) {}
    /** `canUpdate` and `canDelete` are decided here so the frontend only has to follow them. */
    public record Detail(String id, String name, long userCount, long enabledUserCount, long adminCount,
                         long managedTenantCount, boolean current, boolean managed, boolean canUpdate, boolean canDelete,
                         String status, Long expiresAt, Integer maxUsers) {}
    public record StatusInput(String status) {}
    /** expiresAt is an ISO date or date-time in the server's zone; null removes the expiry. */
    public record PlanInput(String expiresAt, Integer maxUsers) {}

    public Page page(String keyword, int page, int size) {
        var actor = access.require("tenants", false);
        String term = keyword == null ? "" : keyword.strip();
        if (term.length() > 80 || page < 1 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请检查搜索条件和页码");

        String range = "(tenant_id=? OR (?=TRUE AND managed_by=?))";
        String filter = " AND (?='' OR POSITION(? IN tenant_id)>0 OR POSITION(? IN tenant_name)>0)";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_tenant WHERE " + range + filter,
                Long.class, actor.tenantId, actor.tenantManager, actor.id, term, term, term);
        long offset = (page - 1L) * size;
        boolean writable = access.can("tenants", true);
        List<Tenant> items = jdbc.query("""
                SELECT t.tenant_id, t.tenant_name,
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE),
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE AND u.enabled=TRUE),
                       t.managed_by, t.status, t.expires_at, t.max_users
                FROM sys_tenant t
                WHERE (t.tenant_id=? OR (?=TRUE AND t.managed_by=?))
                  AND (?='' OR POSITION(? IN t.tenant_id)>0 OR POSITION(? IN t.tenant_name)>0)
                ORDER BY CASE WHEN t.tenant_id=? THEN 0 ELSE 1 END, t.tenant_id
                LIMIT ? OFFSET ?
                """, (rs, row) -> {
            boolean current = actor.tenantId.equals(rs.getString(1));
            boolean managed = rs.getObject(5) != null && actor.id.equals(rs.getLong(5));
            long users = rs.getLong(3);
            return new Tenant(rs.getString(1), rs.getString(2), users, rs.getLong(4), current, managed,
                    writable && (current || managed), writable && actor.tenantManager && managed && !current && users == 0,
                    rs.getString(6), (Long) rs.getObject(7), (Integer) rs.getObject(8));
        },
                actor.tenantId, actor.tenantManager, actor.id, term, term, term, actor.tenantId, size, offset);
        
        return new Page(items, total);
    }

    public Detail current() {
        Account actor = access.require("tenant", false);
        return detail(actor, actor.tenantId);
    }

    public Detail get(String tenantId) {
        return detail(access.require("tenants", false), tenantId);
    }

    private Detail detail(Account actor, String tenantId) {
        // Only the session tenant and tenants created by the caller are visible; anything else is "not found".
        String range = "(tenant_id=? OR (?=TRUE AND managed_by=?)) AND t.tenant_id=?";
        var rows = jdbc.query("""
                SELECT t.tenant_id, t.tenant_name, t.managed_by,
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE),
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE AND u.enabled=TRUE),
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE AND u.enabled=TRUE AND u.role_code='ADMIN'),
                       t.status, t.expires_at, t.max_users
                FROM sys_tenant t WHERE """ + range,
                (rs, n) -> new Object[]{rs.getString(1), rs.getString(2), rs.getObject(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
                        rs.getString(7), rs.getObject(8), rs.getObject(9)},
                actor.tenantId, actor.tenantManager, actor.id, tenantId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "租户不存在");
        var row = rows.getFirst();
        boolean current = actor.tenantId.equals(tenantId);
        boolean managed = row[2] != null && actor.id.equals(((Number) row[2]).longValue());
        long users = (Long) row[3];
        Long managedCount = jdbc.queryForObject("SELECT COUNT(*) FROM sys_tenant WHERE managed_by=?", Long.class, actor.id);
        boolean writable = access.can("tenants", true);
        return new Detail(tenantId, (String) row[1], users, (Long) row[4], (Long) row[5],
                managedCount == null ? 0 : managedCount, current, managed,
                writable && (current || managed),
                writable && actor.tenantManager && managed && !current && users == 0,
                (String) row[6], (Long) row[7], (Integer) row[8]);
    }

    private Detail managed(Account actor, String tenantId) {
        Detail target = detail(actor, tenantId);
        if (!target.canUpdate()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权管理该租户");
        return target;
    }

    @Transactional
    public Detail updateStatus(String tenantId, String status) {
        Account actor = access.require("tenants", true);
        access.require("tenant:status", false);
        access.lockTenant(tenantId);
        Detail target = managed(actor, tenantId);
        if (!"ENABLED".equals(status) && !"DISABLED".equals(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "租户状态只能是启用或停用");
        if ("DISABLED".equals(status) && target.current())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "不能停用当前登录的租户");
        jdbc.update("UPDATE sys_tenant SET status=? WHERE tenant_id=?", status, tenantId);
        return detail(actor, tenantId);
    }

    @Transactional
    public Detail updatePlan(String tenantId, String expiresAt, Integer maxUsers) {
        Account actor = access.require("tenants", true);
        access.require("tenant:plan", false);
        access.lockTenant(tenantId);
        Detail target = managed(actor, tenantId);
        Long expires = null;
        if (expiresAt != null && !expiresAt.isBlank()) {
            try {
                LocalDateTime time = expiresAt.strip().length() <= 10
                        ? LocalDate.parse(expiresAt.strip()).plusDays(1).atStartOfDay()
                        : LocalDateTime.parse(expiresAt.strip().replace(' ', 'T'));
                expires = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            } catch (DateTimeParseException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "到期时间格式应为 yyyy-MM-dd 或 ISO 日期时间");
            }
            if (expires <= System.currentTimeMillis() && target.current())
                throw new ResponseStatusException(HttpStatus.CONFLICT, "当前租户的到期时间必须晚于现在");
        }
        if (maxUsers != null && (maxUsers < 1 || maxUsers > 1000000))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "账号上限须在 1 到 1000000 之间");
        if (maxUsers != null && maxUsers < target.userCount())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号上限不能低于现有账号数 " + target.userCount());
        jdbc.update("UPDATE sys_tenant SET expires_at=?, max_users=? WHERE tenant_id=?", expires, maxUsers, tenantId);
        return detail(actor, tenantId);
    }

    @Transactional
    public Detail update(String tenantId, String tenantName) {
        Account actor = access.require("tenants", true);
        Detail before = detail(actor, tenantId);
        if (!before.canUpdate()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权修改该租户");
        if (tenantName == null || tenantName.isBlank() || tenantName.length() > 80)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "租户名称不能为空且不超过 80 字符");
        access.lockTenant(tenantId);
        jdbc.update("UPDATE sys_tenant SET tenant_name=? WHERE tenant_id=?", tenantName.strip(), tenantId);
        return detail(actor, tenantId);
    }

    @Transactional
    public void delete(String tenantId) {
        Account actor = access.require("tenants", true);
        access.require("tenant:delete", false);
        access.lockTenant(tenantId);
        Detail target = detail(actor, tenantId);
        if (actor.tenantId.equals(tenantId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "不能删除当前登录的租户");
        if (!target.managed()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只能删除自己创建的租户");
        // Every table that carries tenant data must be empty, so nothing is silently orphaned.
        for (String table : List.of("sys_user", "sys_notice", "ai_knowledge", "ai_conversation"))
            if (jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE tenant_id=?", Long.class, tenantId) > 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "租户下仍有账号或业务数据，请先删除或转移后再删除租户");
        for (String table : List.of("sys_role_menu", "sys_role", "sys_menu", "sys_department", "sys_job"))
            jdbc.update("DELETE FROM " + table + " WHERE tenant_id=?", tenantId);
        jdbc.update("DELETE FROM sys_tenant WHERE tenant_id=?", tenantId);
    }

    @Transactional
    public Tenant create(String tenantId, String tenantName) {
        Account actor = access.require("tenants", true);
        access.require("tenant:create", false);
        if (!actor.tenantManager)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权创建租户");
        if (tenantId == null || !tenantId.matches("[a-z][a-z0-9_-]{1,39}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "租户代码须为小写字母开头，2-40 位，仅含小写字母、数字、下划线和短横线");
        if (tenantName == null || tenantName.isBlank() || tenantName.length() > 80)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "租户名称不能为空且不超过 80 字符");

        try {
            jdbc.update("INSERT INTO sys_tenant (tenant_id, tenant_name, managed_by) VALUES (?, ?, ?)",
                    tenantId, tenantName.strip(), actor.id);
            access.initialize(tenantId);
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "租户代码已占用");
        }
        return new Tenant(tenantId, tenantName.strip(), 0, 0, false, true, true, true, "ENABLED", null, null);
    }
}
