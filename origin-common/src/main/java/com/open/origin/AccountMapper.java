package com.open.origin;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Mapper
public interface AccountMapper extends BaseMapper<Account> {
    @Select("SELECT tenant_id FROM sys_tenant WHERE tenant_id = #{tenant}")
    String knownTenant(String tenant);

    default Account requireActor() {
        Account actor = selectById(StpUtil.getLoginIdAsLong());
        if (actor == null || !actor.enabled || actor.deleted)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        return actor;
    }

    default Account requireAdmin() {
        Account actor = requireActor();
        if (!"ADMIN".equals(actor.roleCode))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员权限");
        return actor;
    }

    default Account find(String tenant, String username) {
        return selectOne(new QueryWrapper<Account>().eq("tenant_id", tenant).eq("username", username).eq("deleted", false));
    }
}
