package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lists the signed-in accounts of the current tenant and lets an operator end their sessions. */
@Service
public class OnlineUserService {
    private final AccountMapper accounts;
    private final AccessService access;

    public OnlineUserService(AccountMapper accounts, AccessService access) {
        this.accounts = accounts;
        this.access = access;
    }

    public record View(String id, String username, String nickname, String role, String department, String job,
                       long loginAt, int sessions, boolean current, boolean canKick) {}

    public List<View> list(String keyword) {
        Account actor = access.require("online", false);
        boolean writable = access.can("online", true);
        Map<Long, Integer> sessions = new LinkedHashMap<>();
        for (String token : StpUtil.searchTokenValue("", 0, -1, false)) {
            Object loginId = StpUtil.getLoginIdByToken(token);
            if (loginId != null) sessions.merge(Long.valueOf(loginId.toString()), 1, Integer::sum);
        }
        String term = keyword == null ? "" : keyword.strip();
        if (sessions.isEmpty() || term.length() > 60) return List.of();
        var query = new QueryWrapper<Account>().in("id", new ArrayList<>(sessions.keySet()))
                .eq("tenant_id", actor.tenantId).eq("deleted", false)
                .and(!term.isBlank(), q -> q.apply("POSITION({0} IN username) > 0", term).or().apply("POSITION({0} IN nickname) > 0", term));
        access.limitUsers(query, actor);
        List<View> result = new ArrayList<>();
        for (Account user : accounts.selectList(query.orderByDesc("last_login_at"))) {
            var session = StpUtil.getSessionByLoginId(user.id, false);
            result.add(new View(user.id.toString(), user.username, user.nickname, user.roleCode, user.departmentCode,
                    user.jobCode, session == null ? user.lastLoginAt : session.getCreateTime(), sessions.get(user.id),
                    user.id.equals(actor.id), writable && !user.id.equals(actor.id)));
        }
        return result;
    }

    public void kick(long id) {
        Account actor = access.require("online", true);
        if (actor.id == id) throw new ResponseStatusException(HttpStatus.CONFLICT, "不能强制下线当前账号，请使用退出登录");
        Account user = accounts.selectOne(new QueryWrapper<Account>().eq("id", id).eq("tenant_id", actor.tenantId).eq("deleted", false));
        if (user == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "用户不存在");
        StpUtil.logout(user.id);
    }
}
