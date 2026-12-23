package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@Service
public class UserManagementService {
    private final AccountMapper accounts;
    private final JdbcTemplate jdbc;
    private final AccessService access;
    private final OrganizationService organization;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public UserManagementService(AccountMapper accounts, JdbcTemplate jdbc, AccessService access, OrganizationService organization) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.access = access;
        this.organization = organization;
    }

    public record Tenant(String id, String name) {}
    public record Scope(String home, boolean canCreateTenant, List<Tenant> tenants) {}
    public record View(String id, String username, String nickname, String tenantId, String role,
                       boolean enabled, boolean protectedAccount, int revision, String department, String job) {}
    public record Page(List<View> items, long total) {}
    public record Save(@NotBlank @Pattern(regexp="[a-zA-Z0-9_.一-龥-]{2,50}") String username,
                       @NotNull @Size(max=60) String nickname, @NotBlank @Size(max=40) String tenantId,
                       @NotNull @Pattern(regexp="[A-Z][A-Z0-9_-]{0,23}") String role, @NotNull Boolean enabled,
                       String password, Integer revision, String newTenantName,
                       @Size(max=24) String department, @Size(max=24) String job) {}
    public record Reset(@NotBlank String password, @NotNull Integer revision) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static View view(Account user, Account actor) {
        return new View(user.id.toString(), user.username, user.nickname, user.tenantId, user.roleCode,
                user.enabled, user.tenantManager || user.id.equals(actor.id), user.revision, user.departmentCode, user.jobCode);
    }

    private List<Tenant> allowed(Account actor) {
        return jdbc.query("SELECT tenant_id, tenant_name FROM sys_tenant WHERE tenant_id = ? OR managed_by = ? ORDER BY tenant_id",
                (rs, i) -> new Tenant(rs.getString(1), rs.getString(2)), actor.tenantId, actor.tenantManager ? actor.id : null);
    }

    public Scope scope() {
        var actor = access.require("users", false);
        return new Scope(actor.tenantId, actor.tenantManager, allowed(actor));
    }

    public OrganizationService.Options options(String tenant) {
        checkTenant(access.require("users", false),tenant);
        return organization.assignments(tenant);
    }

    private void checkTenant(Account actor, String tenant) {
        if (allowed(actor).stream().noneMatch(t -> t.id.equals(tenant)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权管理该租户");
    }

    public Page page(String tenant, String keyword, String role, Boolean enabled, String department, String job, int page, int size) {
        var actor = access.require("users", false);
        if (tenant == null) tenant = actor.tenantId;
        checkTenant(actor, tenant);
        if (page < 1 || size < 1 || size > 100 || keyword.length() > 60) throw bad("请检查查询条件和页码");
        var query = new QueryWrapper<Account>().eq("tenant_id", tenant).eq("deleted", false)
                .eq(!department.isBlank(), "department_code", department).eq(!job.isBlank(), "job_code", job)
                .eq(enabled != null, "enabled", enabled).eq(!role.isBlank(), "role_code", role);
        access.limitUsers(query,actor);
        if (!keyword.isBlank()) {
            String term = keyword.strip();
            query.and(q -> q.apply("POSITION({0} IN username) > 0", term)
                    .or().apply("POSITION({0} IN nickname) > 0", term)
                    .or().apply("POSITION({0} IN CAST(id AS CHAR(24))) > 0", term));
        }
        long total = accounts.selectCount(query);
        query.orderByAsc("id").last("LIMIT " + size + " OFFSET " + ((page - 1L) * size));
        return new Page(accounts.selectList(query).stream().map(u -> view(u, actor)).toList(), total);
    }

    private Account target(Account actor, long id, boolean lock) {
        var query = new QueryWrapper<Account>().eq("id", id).eq("deleted", false)
                .in("tenant_id", allowed(actor).stream().map(Tenant::id).toList());
        access.limitUsers(query,actor);
        if (lock) query.last("FOR UPDATE");
        Account user = accounts.selectOne(query);
        if (user == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户不存在或不在管理范围内");
        return user;
    }

    public View get(long id) {
        var actor = access.require("users", false);
        return view(target(actor, id, false), actor);
    }

    private String hash(String password) {
        if (password == null || password.isBlank() || password.length() < 12 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw bad("密码至少 12 个字符，UTF-8 编码不能超过 72 字节");
        return encoder.encode(password);
    }

    // Serialize membership changes for each tenant before checking the last active administrator.
    private Account mutable(Account actor, long id, Integer revision) {
        Account before = target(actor, id, false);
        jdbc.queryForObject("SELECT tenant_id FROM sys_tenant WHERE tenant_id = ? FOR UPDATE",
                String.class, before.tenantId);
        Account user = target(actor, id, true);
        if (user.tenantManager || actor.id.equals(user.id))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "不能在此操作当前账号或初始管理员");
        if (revision == null || user.revision != revision || !user.tenantId.equals(before.tenantId))
            throw conflict("用户资料已变化，请刷新后再操作");
        return user;
    }

    private void ensureAnotherAdmin(Account user) {
        if (user.enabled && "ADMIN".equals(user.roleCode)
                && accounts.selectCount(new QueryWrapper<Account>().eq("tenant_id", user.tenantId)
                .eq("role_code", "ADMIN").eq("enabled", true).eq("deleted", false).ne("id", user.id)) == 0)
            throw conflict("请至少保留一名启用的租户管理员");
    }

    private void save(Account user, boolean create) {
        try {
            if (create) accounts.insert(user);
            else {
                user.revision++;
                accounts.updateById(user);
                StpUtil.logout(user.id);
            }
        } catch (DuplicateKeyException duplicate) {
            throw conflict("该租户下的用户名已存在");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public View saveProfile(Long id, Save input) {
        Account actor = access.require("users", true);
        boolean create = id == null;
        if (create) access.require("user:create", false);
        if (input.newTenantName != null) {
            if (!create || !actor.tenantManager)
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权创建租户");
            if (!input.tenantId.matches("[a-z][a-z0-9_-]{1,39}") || input.newTenantName.isBlank()
                    || input.newTenantName.length() > 80 || !"ADMIN".equals(input.role) || !input.enabled)
                throw bad("请检查租户代码、名称，并为新租户设置启用的管理员");
            try {
                jdbc.update("INSERT INTO sys_tenant (tenant_id, tenant_name, managed_by) VALUES (?, ?, ?)",
                        input.tenantId, input.newTenantName.strip(), actor.id);
                access.initialize(input.tenantId);
            } catch (DuplicateKeyException duplicate) {
                throw conflict("租户代码已占用");
            }
        } else checkTenant(actor, input.tenantId);

        Account user = create ? new Account() : mutable(actor, id, input.revision);
        boolean moving = !create && !input.tenantId.equals(user.tenantId);
        access.lockTenant(input.tenantId);
        if (!create && (moving || !input.enabled)) checkLeader(user);
        String dept = input.department == null ? (moving ? "" : user.departmentCode) : input.department;
        if (create || moving) {
            Integer limit = jdbc.queryForObject("SELECT max_users FROM sys_tenant WHERE tenant_id=?", Integer.class, input.tenantId);
            long existing = accounts.selectCount(new QueryWrapper<Account>().eq("tenant_id", input.tenantId).eq("deleted", false));
            if (limit != null && existing >= limit)
                throw conflict("该租户账号数已达上限 " + limit + "，请调整上限或复用现有账号");
        }
        String job = input.job == null ? (moving ? "" : user.jobCode) : input.job;
        access.validateAssignment(input.tenantId, input.role, dept, job);
        user.departmentCode = dept;
        user.jobCode = job;
        if (create) user.passwordHash = hash(input.password);
        else {
            if (input.password != null) throw bad("请通过重置密码功能修改密码");
            if (!input.tenantId.equals(user.tenantId) || !"ADMIN".equals(input.role) || !input.enabled)
                ensureAnotherAdmin(user);
        }
        user.tenantId = input.tenantId;
        user.username = input.username;
        user.nickname = input.nickname.strip();
        user.roleCode = input.role;
        user.enabled = input.enabled;
        save(user, create);
        return view(user, actor);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reset(long id, Reset input) {
        var actor = access.require("users", true);
        access.require("user:reset-password", false);
        var user = mutable(actor, id, input.revision);
        user.passwordHash = hash(input.password);
        jdbc.update("DELETE FROM sys_login_guard WHERE tenant_id=? AND username=?", user.tenantId, user.username);
        save(user, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void remove(long id, int revision) {
        var actor = access.require("users", true);
        access.require("user:delete", false);
        var user = mutable(actor, id, revision);
        ensureAnotherAdmin(user);
        checkLeader(user);
        user.departmentCode = "";
        user.jobCode = "";
        user.enabled = false;
        user.deleted = true;
        user.username = "~" + UUID.randomUUID();
        user.nickname = "";
        user.passwordHash = "!";
        save(user, false);
    }

    private void checkLeader(Account user) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM sys_department WHERE tenant_id=? AND leader_id=?",
                Integer.class, user.tenantId, user.id) > 0) throw conflict("请先调整该用户负责的部门");
    }
}
