package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;

@RestController
@RequestMapping("/api/system")
public class UserController {
    private final AccountMapper accounts;

    public UserController(AccountMapper accounts) {
        this.accounts = accounts;
    }

    record UserView(String id, String username, String role) {}

    @GetMapping("/users")
    public List<UserView> users() {
        Account actor = accounts.selectById(StpUtil.getLoginIdAsLong());
        if (actor == null || !"ADMIN".equals(actor.roleCode))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员权限");
        return accounts.selectList(new QueryWrapper<Account>().select("id", "username", "role_code")
                .eq("tenant_id", actor.tenantId).orderByAsc("id"))
            .stream().map(a -> new UserView(a.id.toString(), a.username, a.roleCode)).toList();
    }
}
