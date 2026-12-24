package com.open.origin;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@Service
public class SettingService {
    private final JdbcTemplate db;
    private final AccessService access;

    public SettingService(JdbcTemplate db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    public record Setting(String code, String name, String value, String settingType, String remark, int revision) {}

    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }
    private static ResponseStatusException conflict(String msg) { return new ResponseStatusException(HttpStatus.CONFLICT, msg); }
    private static String clean(String input) { return input == null ? "" : input.strip(); }

    public List<Setting> list() {
        String tenant = access.require("settings", false).tenantId;
        return db.query("SELECT * FROM sys_setting WHERE tenant_id=? ORDER BY code",
                (rs, i) -> new Setting(rs.getString("code"), rs.getString("name"), rs.getString("setting_value"),
                        rs.getString("setting_type"), rs.getString("remark"), rs.getInt("revision")), tenant);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void save(String existing, Setting item) {
        String tenant = access.require("settings", true).tenantId;
        access.lockTenant(tenant);
        String code = item.code();
        if (code == null || !code.matches("[a-z][a-z0-9_.-]{0,59}") || (existing != null && !existing.equals(code)))
            throw bad("编码格式错误或尝试修改编码");
        if (clean(item.name()).isEmpty() || item.name().length() > 120 || clean(item.value()).length() > 1000
                || clean(item.remark()).length() > 300) throw bad("请核对名称、值和备注");
        if (!Set.of("STRING","NUMBER","BOOLEAN").contains(item.settingType())) throw bad("参数类型无效");
        try {
            if (existing == null) {
                db.update("INSERT INTO sys_setting(tenant_id,code,name,setting_value,setting_type,remark) VALUES (?,?,?,?,?,?)",
                        tenant, code, item.name().strip(), item.value().strip(), item.settingType(), clean(item.remark()));
            } else if (db.update("UPDATE sys_setting SET name=?,setting_value=?,setting_type=?,remark=?,revision=revision+1 WHERE tenant_id=? AND code=? AND revision=?",
                    item.name().strip(), item.value().strip(), item.settingType(), clean(item.remark()), tenant, code, item.revision()) != 1)
                throw conflict("记录已变化，请刷新列表");
        } catch (DuplicateKeyException e) { throw conflict("该租户已使用此编码"); }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void remove(String code, int revision) {
        String tenant = access.require("settings", true).tenantId;
        access.lockTenant(tenant);
        if (!db.queryForList("SELECT code FROM sys_setting WHERE tenant_id=? AND code=?", String.class, tenant, code).contains(code))
            throw bad("参数配置不存在");
        if (db.update("DELETE FROM sys_setting WHERE tenant_id=? AND code=? AND revision=?", tenant, code, revision) != 1)
            throw conflict("记录已变化，请刷新列表");
    }
}
