package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AccountMapper accounts;
    private final LoginSessionService sessions;
    private final LoginGuard guard;
    private final TenantState tenants;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String dummy = encoder.encode("invalid");

    public AuthController(AccountMapper accounts, LoginSessionService sessions, LoginGuard guard, TenantState tenants) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.guard = guard;
        this.tenants = tenants;
    }

    @Bean
    ApplicationRunner bootstrap(@Value("${ORIGIN_ADMIN_PASSWORD:}") String password) {
        return args -> {
            // Bootstrap is first-run only: any account ever created in the default tenant
            // (including a deleted one) disables it, so a stale env var cannot resurrect admin.
            if (password.isBlank() || accounts.find("default", "admin") != null) return;
            if (accounts.selectCount(new QueryWrapper<Account>().eq("tenant_id", "default")) > 0) return;
            if (password.length() < 12) throw new IllegalArgumentException("初始密码至少 12 位");
            Account admin = new Account();
            admin.tenantId = "default";
            admin.username = "admin";
            admin.roleCode = "ADMIN";
            admin.tenantManager = true;
            admin.passwordHash = encoder.encode(password);
            try {
                accounts.insert(admin);
            } catch (DuplicateKeyException race) {
                if (accounts.find("default", "admin") == null
                        && accounts.selectCount(new QueryWrapper<Account>().eq("tenant_id", "default")) == 0) throw race;
            }
        };
    }

    record Login(@NotBlank @Size(max=40) String tenant, @NotBlank @Size(max=50) String username,
                 @NotBlank @Size(max=72) String password) {}

    @PostMapping("/login")
    @Audited(value = "账号登录", login = true)
    public Map<String, String> login(@Valid @RequestBody Login login, HttpServletRequest request) {
        guard.assertNotLocked(login.tenant(), login.username());
        Account account = accounts.selectOne(new QueryWrapper<Account>().eq("tenant_id", login.tenant())
                .eq("username", login.username()).eq("deleted", false));
        // Expensive password verification runs without holding a database lock.
        AuditTrail.loginAttempt(request, account, account == null ? accounts.knownTenant(login.tenant()) : account.tenantId);
        tenants.requireUsable(login.tenant());
        if (login.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72 ||
                !encoder.matches(login.password(), account == null ? dummy : account.passwordHash)
                || account == null || !account.enabled)
        {
            guard.failed(login.tenant(), login.username());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "租户、用户名或密码错误");
        }
        guard.clear(login.tenant(), login.username());
        String ip = clientIp(request);
        String device = request.getHeader("User-Agent");
        if (device != null && device.length() > 200) device = device.substring(0, 200);
        return sessions.issue(account, ip, device);
    }

    @PostMapping("/logout")
    @Audited("退出登录")
    public void logout() {
        StpUtil.logout();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isBlank()) return ip.split(",")[0].trim();
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isBlank()) return ip.trim();
        return request.getRemoteAddr();
    }
}
