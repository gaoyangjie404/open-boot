package com.open.origin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Statement;
import java.util.List;
import java.util.Set;

@Service
public class NoticeService {
    private final JdbcTemplate db;
    private final AccountMapper accounts;
    private final AccessService access;

    public NoticeService(JdbcTemplate db, AccountMapper accounts, AccessService access) {
        this.db = db;
        this.accounts = accounts;
        this.access = access;
    }

    public record Item(String id, String title, String content, String type, String severity,
                       boolean read, String createdAt, String status, long recipients) {}
    public record Page(List<Item> items, long total) {}
    public record Option(String code, String name) {}
    public record UserOption(String id, String username, String nickname, String role, String department) {}
    public record Audience(List<Option> roles, List<Option> departments, List<UserOption> users) {}
    public record Publish(@NotBlank @Size(max=120) String title,
                          @NotBlank @Size(max=10000) String content,
                          @NotBlank String type, String severity,
                          @NotBlank String audienceType, List<String> audienceValues) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "通知不存在或无权查看");
    }
    private static long offset(int page, int size) {
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw bad("分页参数无效");
        return (long)(page - 1) * size;
    }

    public int unreadCount() {
        Account actor = accounts.requireActor();
        return db.queryForObject("""
                SELECT COUNT(*) FROM sys_notice_recipient r JOIN sys_notice n
                  ON n.tenant_id=r.tenant_id AND n.id=r.notice_id
                WHERE r.tenant_id=? AND r.user_id=? AND r.is_read=FALSE AND n.status='PUBLISHED'
                """, Integer.class, actor.tenantId, actor.id);
    }

    public Page inbox(int page, int size, String type, boolean unreadOnly) {
        Account actor = accounts.requireActor();
        long offset = offset(page, size);
        if (!type.isEmpty() && !Set.of("NOTICE", "ALERT").contains(type)) throw bad("通知类型无效");
        String typeClause = type.isEmpty() ? "" : " AND n.notice_type=?";
        String unreadClause = unreadOnly ? " AND r.is_read=FALSE" : "";
        String sql = """
                SELECT n.id,n.title,n.content,n.notice_type,n.severity,r.is_read,
                       CAST(n.published_at AS CHAR),n.status,0
                FROM sys_notice_recipient r JOIN sys_notice n
                  ON n.tenant_id=r.tenant_id AND n.id=r.notice_id
                WHERE r.tenant_id=? AND r.user_id=? AND n.status='PUBLISHED'
                """ + typeClause + unreadClause + " ORDER BY n.published_at DESC,n.id DESC LIMIT ? OFFSET ?";
        String countSql = "SELECT COUNT(*) FROM sys_notice_recipient r JOIN sys_notice n ON n.tenant_id=r.tenant_id AND n.id=r.notice_id "
                + "WHERE r.tenant_id=? AND r.user_id=? AND n.status='PUBLISHED'" + typeClause + unreadClause;
        Object[] args = type.isEmpty()
                ? new Object[]{actor.tenantId, actor.id, size, offset}
                : new Object[]{actor.tenantId, actor.id, type, size, offset};
        Object[] countArgs = type.isEmpty() ? new Object[]{actor.tenantId, actor.id}
                : new Object[]{actor.tenantId, actor.id, type};
        return new Page(db.query(sql, (rs, i) -> new Item(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getBoolean(6), rs.getString(7), rs.getString(8), rs.getLong(9)), args),
                db.queryForObject(countSql, Long.class, countArgs));
    }

    public Audience audience() {
        Account actor = access.require("notices", true);
        var roles = db.query("SELECT code,name FROM sys_role WHERE tenant_id=? AND enabled=TRUE ORDER BY sort_order,code",
                (rs, i) -> new Option(rs.getString(1), rs.getString(2)), actor.tenantId);
        var departments = db.query("SELECT code,name FROM sys_department WHERE tenant_id=? AND enabled=TRUE ORDER BY sort_order,code",
                (rs, i) -> new Option(rs.getString(1), rs.getString(2)), actor.tenantId);
        var users = db.query("""
                SELECT id,username,nickname,role_code,department_code FROM sys_user
                WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE ORDER BY username,id LIMIT 2000
                """, (rs, i) -> new UserOption(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5)), actor.tenantId);
        return new Audience(roles, departments, users);
    }

    @Transactional
    public String publish(Publish input) {
        Account actor = access.require("notices", true);
        String type = input.type().strip().toUpperCase();
        String severity = input.severity() == null ? "NORMAL" : input.severity().strip().toUpperCase();
        String audienceType = input.audienceType().strip().toUpperCase();
        List<String> values = input.audienceValues() == null ? List.of() : input.audienceValues().stream().distinct().toList();
        if (!Set.of("NOTICE", "ALERT").contains(type) || !Set.of("NORMAL", "WARNING", "CRITICAL").contains(severity))
            throw bad("通知类型或级别无效");
        if (input.title().isBlank() || input.content().isBlank()) throw bad("标题和内容不能为空");
        if (!Set.of("ALL", "ROLE", "DEPARTMENT", "USERS").contains(audienceType)) throw bad("接收范围无效");
        if (audienceType.equals("ALL") && !values.isEmpty()) throw bad("全体成员范围无需指定对象");
        if (!audienceType.equals("ALL") && values.isEmpty()) throw bad("请选择接收对象");
        if (values.size() > 2000) throw bad("一次最多选择 2000 个接收对象");

        List<Long> recipients;
        switch (audienceType) {
            case "ALL" -> recipients = db.queryForList("SELECT id FROM sys_user WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE",
                    Long.class, actor.tenantId);
            case "ROLE" -> {
                if (!db.queryForList("SELECT code FROM sys_role WHERE tenant_id=? AND enabled=TRUE", String.class, actor.tenantId).containsAll(values))
                    throw bad("接收角色不属于当前租户或已停用");
                String marks = String.join(",", java.util.Collections.nCopies(values.size(), "?"));
                var args = new java.util.ArrayList<Object>(); args.add(actor.tenantId); args.addAll(values);
                recipients = db.queryForList("SELECT id FROM sys_user WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE AND role_code IN (" + marks + ")", Long.class, args.toArray());
            }
            case "DEPARTMENT" -> {
                if (!db.queryForList("SELECT code FROM sys_department WHERE tenant_id=? AND enabled=TRUE", String.class, actor.tenantId).containsAll(values))
                    throw bad("接收部门不属于当前租户或已停用");
                String marks = String.join(",", java.util.Collections.nCopies(values.size(), "?"));
                var args = new java.util.ArrayList<Object>(); args.add(actor.tenantId); args.addAll(values);
                recipients = db.queryForList("SELECT id FROM sys_user WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE AND department_code IN (" + marks + ")", Long.class, args.toArray());
            }
            default -> {
                List<Long> ids;
                try { ids = values.stream().map(Long::valueOf).toList(); }
                catch (NumberFormatException e) { throw bad("接收用户 ID 无效"); }
                if (db.queryForList("SELECT id FROM sys_user WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE AND id IN (" + String.join(",", java.util.Collections.nCopies(ids.size(), "?")) + ")",
                        Long.class, combine(actor.tenantId, ids)).size() != ids.size()) throw bad("接收用户必须是当前租户的启用账号");
                recipients = ids;
            }
        }
        if (recipients.isEmpty()) throw bad("所选范围没有启用用户");

        KeyHolder key = new GeneratedKeyHolder();
        db.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO sys_notice(tenant_id,title,content,notice_type,severity,status,creator_id)
                    VALUES (?,?,?,?,?,'PUBLISHED',?)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, actor.tenantId); statement.setString(2, input.title().strip());
            statement.setString(3, input.content().strip()); statement.setString(4, type);
            statement.setString(5, severity); statement.setLong(6, actor.id);
            return statement;
        }, key);
        Number generated = key.getKey();
        if (generated == null) throw new IllegalStateException("无法生成通知编号");
        long noticeId = generated.longValue();
        for (Long userId : recipients)
            db.update("INSERT INTO sys_notice_recipient(tenant_id,notice_id,user_id) VALUES (?,?,?)", actor.tenantId, noticeId, userId);
        return Long.toString(noticeId);
    }

    private static Object[] combine(String tenant, List<Long> ids) {
        Object[] values = new Object[ids.size() + 1]; values[0] = tenant;
        for (int i = 0; i < ids.size(); i++) values[i + 1] = ids.get(i);
        return values;
    }

    public void markRead(long id) {
        Account actor = accounts.requireActor();
        int changed = db.update("UPDATE sys_notice_recipient SET is_read=TRUE,read_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND notice_id=? AND user_id=? AND is_read=FALSE",
                actor.tenantId, id, actor.id);
        if (changed == 0 && db.queryForObject("SELECT COUNT(*) FROM sys_notice_recipient WHERE tenant_id=? AND notice_id=? AND user_id=?",
                Integer.class, actor.tenantId, id, actor.id) == 0) throw missing();
    }

    public void markAllRead() {
        Account actor = accounts.requireActor();
        db.update("""
                UPDATE sys_notice_recipient r JOIN sys_notice n ON n.tenant_id=r.tenant_id AND n.id=r.notice_id
                SET r.is_read=TRUE,r.read_at=CURRENT_TIMESTAMP(3)
                WHERE r.tenant_id=? AND r.user_id=? AND r.is_read=FALSE AND n.status='PUBLISHED'
                """, actor.tenantId, actor.id);
    }

    public Page adminPage(int page, int size, String keyword, String type) {
        Account actor = access.require("notices", false);
        long offset = offset(page, size);
        if (!type.isEmpty() && !Set.of("NOTICE", "ALERT").contains(type)) throw bad("通知类型无效");
        String typeClause = type.isEmpty() ? "" : " AND n.notice_type=?";
        String keywordClause = keyword.isBlank() ? "" : " AND (n.title LIKE ? OR n.content LIKE ?)";
        var args = new java.util.ArrayList<Object>(); args.add(actor.tenantId);
        if (!type.isEmpty()) args.add(type);
        if (!keyword.isBlank()) { args.add("%" + keyword.strip() + "%"); args.add("%" + keyword.strip() + "%"); }
        args.add(size); args.add(offset);
        var countArgs = args.subList(0, args.size() - 2).toArray();
        String where = "WHERE n.tenant_id=?" + typeClause + keywordClause;
        String sql = """
                SELECT n.id,n.title,n.content,n.notice_type,n.severity,FALSE,
                       CAST(n.published_at AS CHAR),n.status,
                       (SELECT COUNT(*) FROM sys_notice_recipient r WHERE r.tenant_id=n.tenant_id AND r.notice_id=n.id)
                FROM sys_notice n
                """ + where + " ORDER BY n.published_at DESC,n.id DESC LIMIT ? OFFSET ?";
        return new Page(db.query(sql, (rs, i) -> new Item(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), false, rs.getString(7), rs.getString(8), rs.getLong(9)), args.toArray()),
                db.queryForObject("SELECT COUNT(*) FROM sys_notice n " + where, Long.class, countArgs));
    }

    public void revoke(long id) {
        Account actor = access.require("notices", true);
        if (db.update("UPDATE sys_notice SET status='REVOKED' WHERE tenant_id=? AND id=? AND status='PUBLISHED'", actor.tenantId, id) != 1)
            throw missing();
    }

    /** System-triggered alert notice: no login session, delivered to every enabled user of the tenant. */
    @Transactional
    public long publishSystem(String tenantId, String title, String content, String severity) {
        db.update("INSERT INTO sys_notice(tenant_id,title,content,notice_type,severity,status,creator_id) "
                + "VALUES (?,?,?,'ALERT',?,'PUBLISHED',0)", tenantId, title, content, severity);
        Long generated = db.queryForObject("SELECT id FROM sys_notice WHERE tenant_id=? AND title=? AND status='PUBLISHED'",
                Long.class, tenantId, title);
        if (generated == null) throw new IllegalStateException("无法生成通知编号");
        db.update("INSERT INTO sys_notice_recipient(tenant_id,notice_id,user_id) SELECT ?,?,id FROM sys_user WHERE tenant_id=? AND enabled=TRUE AND deleted=FALSE",
                tenantId, generated, tenantId);
        return generated;
    }
}
