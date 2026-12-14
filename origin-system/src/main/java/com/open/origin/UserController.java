package com.open.origin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/system")
public class UserController {
    private final AccountMapper accounts;
    private final AccessService access;

    public UserController(AccountMapper accounts, AccessService access) {
        this.accounts = accounts;
        this.access = access;
    }

    record UserView(String id, String username, String role) {}

    @GetMapping("/users")
    @Audited("查询用户目录")
    public List<UserView> users() {
        Account actor = access.require("users", false);
        var query = new QueryWrapper<Account>().select("id", "username", "role_code")
                .eq("tenant_id", actor.tenantId).eq("deleted", false).orderByAsc("id");
        access.limitUsers(query, actor);
        return accounts.selectList(query)
            .stream().map(a -> new UserView(a.id.toString(), a.username, a.roleCode)).toList();
    }
}
