package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Objects;

@Service
public class LoginSessionService {
    private final AccountMapper accounts;

    public LoginSessionService(AccountMapper accounts) { this.accounts = accounts; }

    @Transactional
    public Map<String, String> issue(Account verified, String loginIp, String loginDevice) {
        // User management holds the same row lock through its session revocation.
        // Either we see the new version, or that operation revokes the token issued here.
        Account current = accounts.selectOne(new QueryWrapper<Account>().eq("id", verified.id).last("FOR UPDATE"));
        if (current == null || !current.enabled || current.deleted || current.revision != verified.revision
                || !Objects.equals(current.passwordHash, verified.passwordHash)
                || !Objects.equals(current.tenantId, verified.tenantId)
                || !Objects.equals(current.username, verified.username))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号资料已变化，请重新登录");
        current.lastLoginAt = System.currentTimeMillis();
        current.loginIp = loginIp != null ? loginIp : "";
        current.loginDevice = loginDevice != null ? loginDevice : "";
        accounts.updateById(current);
        StpUtil.login(current.id);
        return Map.of("token", StpUtil.getTokenValue(), "tenant", current.tenantId, "username", current.username);
    }
}
