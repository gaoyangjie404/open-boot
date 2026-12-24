package com.open.origin;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;

@TableName("sys_user")
public class Account {
    public Long id;
    public String tenantId;
    public String username;
    @JsonIgnore
    public String passwordHash;
    public String roleCode;
    public String departmentCode = "";
    public String jobCode = "";
    public String nickname;
    public boolean enabled = true;
    public boolean deleted;
    public boolean tenantManager;
    public int revision;
    public long lastLoginAt;
    public String loginIp = "";
    public String loginDevice = "";
}
