package com.open.origin;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AccountMapper extends BaseMapper<Account> {
    default Account find(String tenant, String username) {
        return selectOne(new QueryWrapper<Account>().eq("tenant_id", tenant).eq("username", username));
    }
}
