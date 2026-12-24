package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Self-service endpoints: every logged-in account maintains its own profile and password. */
@RestController
@RequestMapping("/api/auth")
public class ProfileController {
    private final AccountMapper accounts;
    private final LoginSessionService sessions;
    private final LoginGuard guard;
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public ProfileController(AccountMapper accounts, LoginSessionService sessions, LoginGuard guard, JdbcTemplate jdbc) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.guard = guard;
        this.jdbc = jdbc;
    }

    public record Me(String id, String username, String nickname, String tenant, String role,
                     String department, String job, long lastLoginAt, String loginIp, String loginDevice) {}

    public record Nickname(@NotNull @Size(max=60) String nickname) {}
    public record Password(@NotBlank @Size(max=72) String oldPassword, @NotBlank @Size(max=72) String newPassword) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @GetMapping("/me")
    public Me me() {
        Account actor = accounts.requireActor();
        return new Me(actor.id.toString(), actor.username, actor.nickname, actor.tenantId, actor.roleCode,
                actor.departmentCode, actor.jobCode, actor.lastLoginAt, actor.loginIp, actor.loginDevice);
    }

    @PutMapping("/profile")
    @Audited("修改个人资料")
    public Me updateProfile(@Valid @RequestBody Nickname input) {
        Account actor = accounts.requireActor();
        if (input.nickname == null || input.nickname.isBlank()) throw bad("昵称不能为空");
        actor.nickname = input.nickname.strip();
        accounts.updateById(actor);
        return me();
    }

    @PutMapping("/password")
    @Audited("修改本人密码")
    public Map<String, String> changePassword(@Valid @RequestBody Password input, HttpServletRequest request) {
        Account actor = accounts.requireActor();
        guard.assertNotLocked(actor.tenantId, actor.username);
        if (!encoder.matches(input.oldPassword(), actor.passwordHash)) {
            guard.failed(actor.tenantId, actor.username);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "原密码不正确");
        }
        if (input.newPassword().length() < 12
                || input.newPassword().getBytes(StandardCharsets.UTF_8).length > 72)
            throw bad("新密码至少 12 个字符，UTF-8 编码不能超过 72 字节");
        if (input.newPassword().equals(input.oldPassword())) throw bad("新密码不能与原密码相同");
        actor.passwordHash = encoder.encode(input.newPassword());
        actor.revision++;
        accounts.updateById(actor);
        guard.clear(actor.tenantId, actor.username);
        StpUtil.logout(actor.id);
        // The caller keeps working: the new password is already verified, so a fresh token is issued directly.
        String ip = request.getRemoteAddr();
        String device = request.getHeader("User-Agent");
        if (device != null && device.length() > 200) device = device.substring(0, 200);
        return sessions.issue(actor, ip, device);
    }
}
