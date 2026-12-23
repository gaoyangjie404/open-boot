package com.open.origin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

@Service
public class AccessService {
    private final AccountMapper accounts;
    private final JdbcTemplate jdbc;
    static final Set<String> DELEGATED = Set.of("departments", "jobs", "logins", "operations", "ai-chat", "tasks");

    public AccessService(AccountMapper accounts, JdbcTemplate jdbc) {
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    public record Menu(String code, String name, String groupName, String remark, boolean write, String menuType, String permissionCode) {}
    public record Profile(boolean admin, String role, String department, String job, boolean tenantManager, List<Menu> menus) {}

    static boolean admin(Account actor) { return "ADMIN".equals(actor.roleCode); }

    public Profile profile() {
        Account actor = accounts.requireActor();
        var menus = jdbc.query("""
                SELECT m.code, m.name, m.group_name, m.remark, g.can_write, m.menu_type, m.permission_code
                FROM sys_menu m
                LEFT JOIN sys_role r ON r.tenant_id=m.tenant_id AND r.code=? AND r.enabled=TRUE
                LEFT JOIN sys_role_menu g ON g.tenant_id=r.tenant_id AND g.role_code=r.code AND g.menu_code=m.code
                WHERE m.tenant_id=? AND m.enabled=TRUE AND (? OR m.code='session' OR g.menu_code IS NOT NULL)
                ORDER BY m.sort_order,m.code
                """, (rs, i) -> new Menu(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                admin(actor) || rs.getBoolean(5), rs.getString(6), rs.getString(7)), actor.roleCode, actor.tenantId, admin(actor));
        return new Profile(admin(actor), actor.roleCode, actor.departmentCode, actor.jobCode, actor.tenantManager, menus);
    }

    public Account require(String menu, boolean write) {
        Account actor = accounts.requireActor();
        if (!can(menu, write)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前角色无此权限");
        return actor;
    }

    public boolean can(String menu, boolean write) {
        Account actor = accounts.requireActor();
        if (admin(actor)) return jdbc.queryForObject("SELECT COUNT(*) FROM sys_menu WHERE tenant_id=? AND code=? AND enabled=FALSE",
                Integer.class, actor.tenantId, menu) == 0;
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_role_menu g
                JOIN sys_role r ON r.tenant_id=g.tenant_id AND r.code=g.role_code
                JOIN sys_menu m ON m.tenant_id=g.tenant_id AND m.code=g.menu_code
                WHERE g.tenant_id=? AND r.code=? AND m.code=? AND r.enabled=TRUE AND m.enabled=TRUE
                AND (g.can_write=TRUE OR ?=FALSE)
                """, Integer.class, actor.tenantId, actor.roleCode, menu, write) > 0;
    }

    public void limitUsers(QueryWrapper<Account> query, Account actor) {
        if (admin(actor)) return;
        String scope = jdbc.queryForObject("SELECT data_scope FROM sys_role WHERE tenant_id=? AND code=?",
                String.class, actor.tenantId, actor.roleCode);
        if ("SELF".equals(scope) || ("DEPARTMENT".equals(scope) && actor.departmentCode.isEmpty()))
            query.eq("id", actor.id);
        else if ("DEPARTMENT".equals(scope)) query.eq("department_code", actor.departmentCode);
    }

    public void lockTenant(String tenant) {
        jdbc.queryForObject("SELECT tenant_id FROM sys_tenant WHERE tenant_id=? FOR UPDATE", String.class, tenant);
    }

    public void initialize(String tenant) {
        jdbc.update("""
            INSERT INTO sys_menu (tenant_id,code,name,group_name,sort_order,builtin,menu_type,permission_code)
            SELECT ?,code,name,group_name,sort_order,TRUE,'MENU',code FROM sys_menu_template
            """, tenant);
        jdbc.update("""
            INSERT INTO sys_menu (tenant_id,code,name,group_name,sort_order,builtin,menu_type,permission_code)
            SELECT ?,b.code,b.name,b.group_name,b.sort_order,TRUE,'BUTTON',b.code
            FROM (
                SELECT 'user:create' AS code,'新增用户' AS name,'系统管理' AS group_name,210 AS sort_order UNION ALL
                SELECT 'user:reset-password','重置密码','系统管理',220 UNION ALL
                SELECT 'user:delete','删除用户','系统管理',230 UNION ALL
                SELECT 'user:disable','启停用户','系统管理',240 UNION ALL
                SELECT 'user:bind-tenant','改绑租户','系统管理',250 UNION ALL
                SELECT 'tenant:create','新增租户','租户管理',310 UNION ALL
                SELECT 'tenant:delete','删除租户','租户管理',320 UNION ALL
                SELECT 'tenant:status','启停租户','租户管理',330 UNION ALL
                SELECT 'tenant:plan','调整额度','租户管理',340 UNION ALL
                SELECT 'notice:publish','发布通知','系统管理',410 UNION ALL
                SELECT 'notice:revoke','撤回通知','系统管理',420 UNION ALL
                SELECT 'ai:knowledge-manage','知识库维护','AI 客服',510 UNION ALL
                SELECT 'ai:support-claim','领取会话','AI 客服',520 UNION ALL
                SELECT 'audit:export','导出日志','日志审计',610 UNION ALL
                SELECT 'org:manage','组织管理','系统管理',710 UNION ALL
                SELECT 'task:create','新增任务','系统监控',810 UNION ALL
                SELECT 'task:run','立即执行','系统监控',820 UNION ALL
                SELECT 'task:status','启停任务','系统监控',830 UNION ALL
                SELECT 'task:delete','删除任务','系统监控',840 UNION ALL
                SELECT 'alert:manage','告警规则维护','系统监控',850
            ) b
            WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id=? AND m.code=b.code)
            """, tenant, tenant);
        jdbc.update("INSERT INTO sys_role (tenant_id,code,name,sort_order) VALUES (?, 'ADMIN','管理员',0),(?,'MEMBER','成员',10)",
                tenant,tenant);
    }

    public void validateAssignment(String tenant, String role, String department, String job) {
        if (!exists("sys_role", tenant, role) || (!department.isEmpty() && !exists("sys_department", tenant, department))
                || (!job.isEmpty() && !exists("sys_job", tenant, job)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择该租户已启用的角色、部门和岗位");
    }

    private boolean exists(String table, String tenant, String code) {
        return jdbc.queryForList("SELECT code FROM " + table + " WHERE tenant_id=? AND code=? AND enabled=TRUE",
                String.class, tenant, code).contains(code);
    }
}
