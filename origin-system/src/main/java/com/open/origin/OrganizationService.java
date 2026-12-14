package com.open.origin;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@Service
public class OrganizationService {
    private final JdbcTemplate db;
    private final AccessService access;

    public OrganizationService(JdbcTemplate db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    public record Item(String code, String name, int sortOrder, boolean enabled, String remark, int revision,
                       String parent, String leaderId, String groupName, boolean builtin, String dataScope,
                       List<String> menus, List<String> writes, int members) {}
    public record Option(String code, String name) {}
    public record Options(List<Option> roles, List<Option> departments, List<Option> jobs) {}

    private enum Kind {
        roles("sys_role","role_code"), menus("sys_menu",null),
        departments("sys_department","department_code"), jobs("sys_job","job_code");
        final String table;
        final String binding;
        Kind(String table, String binding) { this.table = table; this.binding = binding; }
        static Kind parse(String key) {
            try { return valueOf(key); }
            catch (IllegalArgumentException e) { throw bad("未知管理模块"); }
        }
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
    private static ResponseStatusException conflict(String msg) {
        return new ResponseStatusException(HttpStatus.CONFLICT, msg);
    }
    private static String clean(String input) { return input == null ? "" : input.strip(); }

    private List<Option> options(Kind kind, String tenant) {
        return db.query("SELECT code,name FROM " + kind.table + " WHERE tenant_id=? AND enabled=TRUE ORDER BY sort_order,code",
                (rs, i) -> new Option(rs.getString(1), rs.getString(2)), tenant);
    }

    Options assignments(String tenant) {
        return new Options(options(Kind.roles,tenant), options(Kind.departments,tenant), options(Kind.jobs,tenant));
    }

    public List<Item> list(String key) {
        Kind k = Kind.parse(key);
        String tenant = access.require(key, false).tenantId;
        Map<String,List<String>> grants = new HashMap<>(), writes = new HashMap<>();
        if (k == Kind.roles) {
            db.query("SELECT role_code,menu_code,can_write FROM sys_role_menu WHERE tenant_id=? ORDER BY menu_code",
                    rs -> {
                        grants.computeIfAbsent(rs.getString(1), v -> new ArrayList<>()).add(rs.getString(2));
                        if (rs.getBoolean(3)) writes.computeIfAbsent(rs.getString(1), v -> new ArrayList<>()).add(rs.getString(2));
                    }, tenant);
        }
        String count = k == Kind.menus
                ? "(SELECT COUNT(*) FROM sys_role_menu g WHERE g.tenant_id=t.tenant_id AND g.menu_code=t.code)"
                : "(SELECT COUNT(*) FROM sys_user u WHERE u.tenant_id=t.tenant_id AND u.deleted=FALSE AND u." + k.binding + "=t.code)";
        return db.query("SELECT t.*," + count + " AS links FROM " + k.table
                + " t WHERE tenant_id=? ORDER BY sort_order,code", (rs, i) -> {
            String code = rs.getString("code");
            return new Item(code, rs.getString("name"), rs.getInt("sort_order"), rs.getBoolean("enabled"),
                    rs.getString("remark"), rs.getInt("revision"),
                    k == Kind.departments ? rs.getString("parent_code") : "",
                    k == Kind.departments ? rs.getString("leader_id") : null,
                    k == Kind.menus ? rs.getString("group_name") : "",
                    k == Kind.menus ? rs.getBoolean("builtin") : k == Kind.roles && Set.of("ADMIN","MEMBER").contains(code),
                    k == Kind.roles ? rs.getString("data_scope") : "ALL",
                    grants.getOrDefault(code,List.of()), writes.getOrDefault(code,List.of()), rs.getInt("links"));
        }, tenant);
    }

    private void protect(Kind k, String tenant, String code, boolean delete) {
        if (k == Kind.menus) {
            if (Set.of("dashboard","session","menus","roles","users").contains(code))
                throw conflict("核心菜单不能停用或删除");
            if (delete && db.queryForObject("SELECT builtin FROM sys_menu WHERE tenant_id=? AND code=?", Boolean.class, tenant, code))
                throw conflict("内置菜单只可停用");
            return;
        }
        if (k == Kind.roles && Set.of("ADMIN","MEMBER").contains(code)) throw conflict("系统角色不能停用或删除");
        if (db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE tenant_id=? AND " + k.binding
                + "=? AND deleted=FALSE", Integer.class, tenant, code) > 0) throw conflict("仍有用户绑定，请先调整用户资料");
        if (k == Kind.departments && db.queryForObject("SELECT COUNT(*) FROM sys_department WHERE tenant_id=? AND parent_code=?",
                Integer.class,tenant,code) > 0) throw conflict("请先移走下级部门");
    }

    private void validateDepartment(Account actor, Item input) {
        String tenant = actor.tenantId;
        String parent = clean(input.parent);
        if (!parent.isEmpty() && !parent.matches("[A-Z][A-Z0-9_-]{0,23}")) throw bad("上级部门编码不正确");
        var visited = new HashSet<String>();
        visited.add(input.code);
        while (!parent.isEmpty()) {
            if (!visited.add(parent)) throw bad("部门层级不能形成循环");
            var rows = db.queryForList("SELECT parent_code FROM sys_department WHERE tenant_id=? AND code=? AND enabled=TRUE",
                    String.class, tenant, parent);
            if (rows.isEmpty()) throw bad("上级部门不存在或已停用");
            parent = rows.getFirst();
        }
        if (!clean(input.leaderId).isEmpty()) {
            if (!input.leaderId.matches("[0-9]{1,19}") || new java.math.BigInteger(input.leaderId).bitLength() > 63 ||
                    db.queryForObject("SELECT COUNT(*) FROM sys_user WHERE tenant_id=? AND id=? AND enabled=TRUE AND deleted=FALSE",
                            Integer.class,tenant,Long.valueOf(input.leaderId)) != 1) throw bad("负责人必须是本租户的启用账号");
        }
    }

    private void permissions(String tenant, Item item) {
        if (item.dataScope == null || !Set.of("ALL","DEPARTMENT","SELF").contains(item.dataScope)) throw bad("用户数据范围无效");
        if (item.menus == null || item.writes == null) throw bad("请提供完整的菜单授权");
        var keys = new HashSet<>(item.menus);
        if (!keys.containsAll(item.writes) || !AccessService.DELEGATED.containsAll(item.writes)
                || !db.queryForList("SELECT code FROM sys_menu WHERE tenant_id=?",String.class,tenant).containsAll(keys))
            throw bad("菜单授权或维护权限无效");
        db.update("DELETE FROM sys_role_menu WHERE tenant_id=? AND role_code=?",tenant,item.code);
        for (String key : keys)
            db.update("INSERT INTO sys_role_menu(tenant_id,role_code,menu_code,can_write) VALUES (?,?,?,?)",
                    tenant,item.code,key,item.writes.contains(key));
        db.update("UPDATE sys_role SET data_scope=? WHERE tenant_id=? AND code=?",item.dataScope,tenant,item.code);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void save(String key, String existing, Item item) {
        Kind k = Kind.parse(key);
        var actor = access.require(key, true);
        String tenant = actor.tenantId;
        access.lockTenant(tenant);
        String code = item.code;
        if (code == null || !code.matches(k == Kind.menus ? "[a-z][a-z0-9_-]{0,23}" : "[A-Z][A-Z0-9_-]{0,23}")
                || (existing != null && !existing.equals(code))) throw bad("编码格式错误或尝试修改编码");
        if (clean(item.name).isEmpty() || item.name.length()>60 || clean(item.remark).length()>300
                || item.sortOrder < 0 || item.sortOrder > 9999) throw bad("请核对名称、排序和备注");
        if (k == Kind.roles && code.equals("ADMIN")) throw conflict("内置管理员拥有全部权限，不可修改");
        if (k == Kind.departments) validateDepartment(actor,item);
        if (k == Kind.menus && (clean(item.groupName).isEmpty() || item.groupName.length()>40)) throw bad("请填写菜单分组");
        if (!item.enabled && existing != null) protect(k,tenant,code,false);
        try {
            if (existing == null) {
                if (k == Kind.menus) {
                    db.update("INSERT INTO sys_menu(tenant_id,code,name,sort_order,enabled,remark,group_name) VALUES (?,?,?,?,?,?,?)",
                            tenant,code,item.name.strip(),item.sortOrder,item.enabled,clean(item.remark),item.groupName.strip());
                } else {
                    db.update("INSERT INTO " + k.table + "(tenant_id,code,name,sort_order,enabled,remark) VALUES (?,?,?,?,?,?)",
                            tenant,code,item.name.strip(),item.sortOrder,item.enabled,clean(item.remark));
                }
            } else if (db.update("UPDATE " + k.table + " SET name=?,sort_order=?,enabled=?,remark=?,revision=revision+1"
                    + " WHERE tenant_id=? AND code=? AND revision=?",item.name.strip(),item.sortOrder,item.enabled,
                    clean(item.remark),tenant,code,item.revision) != 1) throw conflict("记录已变化，请刷新列表");
        } catch (DuplicateKeyException e) { throw conflict("该租户已使用此编码"); }
        if (k == Kind.departments)
            db.update("UPDATE sys_department SET parent_code=?,leader_id=? WHERE tenant_id=? AND code=?",
                    clean(item.parent),clean(item.leaderId).isEmpty() ? null : Long.valueOf(item.leaderId),tenant,code);
        if (k == Kind.menus && existing != null)
            db.update("UPDATE sys_menu SET group_name=? WHERE tenant_id=? AND code=?",item.groupName.strip(),tenant,code);
        if (k == Kind.roles) permissions(tenant,item);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void remove(String key, String code, int revision) {
        Kind k = Kind.parse(key);
        String tenant = access.require(key,true).tenantId;
        access.lockTenant(tenant);
        if (!db.queryForList("SELECT code FROM " + k.table + " WHERE tenant_id=? AND code=?", String.class,tenant,code)
                .contains(code)) throw bad("记录不存在");
        protect(k,tenant,code,true);
        if (k == Kind.roles) db.update("DELETE FROM sys_role_menu WHERE tenant_id=? AND role_code=?",tenant,code);
        if (k == Kind.menus && db.queryForObject("SELECT COUNT(*) FROM sys_role_menu WHERE tenant_id=? AND menu_code=?",
                Integer.class,tenant,code) > 0) throw conflict("请先解除该菜单的角色授权");
        if (db.update("DELETE FROM " + k.table + " WHERE tenant_id=? AND code=? AND revision=?",tenant,code,revision) != 1)
            throw conflict("记录已变化，请刷新列表");
    }
}
