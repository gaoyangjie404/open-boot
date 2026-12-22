package com.open.origin;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class TenantManagementService {
    private final JdbcTemplate jdbc;
    private final AccessService access;

    public TenantManagementService(JdbcTemplate jdbc, AccessService access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    public record Tenant(String id, String name, long userCount, long enabledUserCount,
                         boolean current, boolean managed) {}
    public record Page(List<Tenant> items, long total) {}
    public record CreateInput(String tenantId, String tenantName) {}

    public Page page(String keyword, int page, int size) {
        var actor = access.require("tenants", false);
        String term = keyword == null ? "" : keyword.strip();
        if (term.length() > 80 || page < 1 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请检查搜索条件和页码");

        String range = "(tenant_id=? OR (?=TRUE AND managed_by=?))";
        String filter = " AND (?='' OR LOCATE(?, tenant_id)>0 OR LOCATE(?, tenant_name)>0)";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_tenant WHERE " + range + filter,
                Long.class, actor.tenantId, actor.tenantManager, actor.id, term, term, term);
        long offset = (page - 1L) * size;
        List<Tenant> items = jdbc.query("""
                SELECT t.tenant_id, t.tenant_name,
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE),
                       (SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE AND u.enabled=TRUE),
                       t.managed_by
                FROM sys_tenant t
                WHERE (t.tenant_id=? OR (?=TRUE AND t.managed_by=?))
                  AND (?='' OR LOCATE(?, t.tenant_id)>0 OR LOCATE(?, t.tenant_name)>0)
                ORDER BY CASE WHEN t.tenant_id=? THEN 0 ELSE 1 END, t.tenant_id
                LIMIT ? OFFSET ?
                """, (rs, row) -> new Tenant(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4),
                actor.tenantId.equals(rs.getString(1)), rs.getObject(5) != null && actor.id.equals(rs.getLong(5))),
                actor.tenantId, actor.tenantManager, actor.id, term, term, term, actor.tenantId, size, offset);
        return new Page(items, total);
    }

    @Transactional
    public Tenant create(String tenantId, String tenantName) {
        Account actor = access.require("tenants", true);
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
        return new Tenant(tenantId, tenantName.strip(), 0, 0, false, true);
    }
}
