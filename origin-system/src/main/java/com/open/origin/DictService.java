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
public class DictService {
    private final JdbcTemplate db;
    private final AccessService access;

    public DictService(JdbcTemplate db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    public record TypeItem(String code, String name, int sortOrder, boolean enabled, String remark, int revision, int itemCount) {}
    public record DictItem(String typeCode, String code, String label, String value, int sortOrder, boolean enabled, String remark) {}

    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }
    private static ResponseStatusException conflict(String msg) { return new ResponseStatusException(HttpStatus.CONFLICT, msg); }
    private static String clean(String input) { return input == null ? "" : input.strip(); }

    public List<TypeItem> listTypes() {
        String tenant = access.require("dictionary", false).tenantId;
        return db.query("SELECT t.*,(SELECT COUNT(*) FROM sys_dict_item i WHERE i.tenant_id=t.tenant_id AND i.type_code=t.code AND i.enabled=TRUE) AS item_count FROM sys_dict_type t WHERE tenant_id=? ORDER BY sort_order,code",
                (rs, i) -> new TypeItem(rs.getString("code"), rs.getString("name"), rs.getInt("sort_order"),
                        rs.getBoolean("enabled"), rs.getString("remark"), rs.getInt("revision"), rs.getInt("item_count")), tenant);
    }

    public List<DictItem> listItems(String typeCode) {
        String tenant = access.require("dictionary", false).tenantId;
        return db.query("SELECT * FROM sys_dict_item WHERE tenant_id=? AND type_code=? ORDER BY sort_order,code",
                (rs, i) -> new DictItem(rs.getString("type_code"), rs.getString("code"), rs.getString("label"),
                rs.getString("dict_value"), rs.getInt("sort_order"), rs.getBoolean("enabled"), rs.getString("remark")),
                tenant, typeCode);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveType(String existing, TypeItem item) {
        String tenant = access.require("dictionary", true).tenantId;
        access.lockTenant(tenant);
        String code = item.code();
        if (code == null || !code.matches("[a-z][a-z0-9_-]{0,23}") || (existing != null && !existing.equals(code)))
            throw bad("编码格式错误或尝试修改编码");
        if (clean(item.name()).isEmpty() || item.name().length() > 60 || clean(item.remark()).length() > 300
                || item.sortOrder() < 0 || item.sortOrder() > 9999) throw bad("请核对名称、排序和备注");
        try {
            if (existing == null) {
                db.update("INSERT INTO sys_dict_type(tenant_id,code,name,sort_order,enabled,remark) VALUES (?,?,?,?,?,?)",
                        tenant, code, item.name().strip(), item.sortOrder(), item.enabled(), clean(item.remark()));
            } else if (db.update("UPDATE sys_dict_type SET name=?,sort_order=?,enabled=?,remark=?,revision=revision+1 WHERE tenant_id=? AND code=? AND revision=?",
                    item.name().strip(), item.sortOrder(), item.enabled(), clean(item.remark()), tenant, code, item.revision()) != 1)
                throw conflict("记录已变化，请刷新列表");
        } catch (DuplicateKeyException e) { throw conflict("该租户已使用此编码"); }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void removeType(String code, int revision) {
        String tenant = access.require("dictionary", true).tenantId;
        access.lockTenant(tenant);
        if (!db.queryForList("SELECT code FROM sys_dict_type WHERE tenant_id=? AND code=?", String.class, tenant, code).contains(code))
            throw bad("字典类型不存在");
        Integer count = db.queryForObject("SELECT COUNT(*) FROM sys_dict_item WHERE tenant_id=? AND type_code=?", Integer.class, tenant, code);
        if (count != null && count > 0) throw conflict("该字典类型下仍有字典项，请先删除字典项");
        if (db.update("DELETE FROM sys_dict_type WHERE tenant_id=? AND code=? AND revision=?", tenant, code, revision) != 1)
            throw conflict("记录已变化，请刷新列表");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveItem(String typeCode, String existing, DictItem item) {
        String tenant = access.require("dictionary", true).tenantId;
        access.lockTenant(tenant);
        if (!db.queryForList("SELECT code FROM sys_dict_type WHERE tenant_id=? AND code=? AND enabled=TRUE", String.class, tenant, typeCode).contains(typeCode))
            throw bad("字典类型不存在或已停用");
        String code = item.code();
        if (code == null || !code.matches("[a-z][a-z0-9_-]{0,23}") || (existing != null && !existing.equals(code)))
            throw bad("编码格式错误或尝试修改编码");
        if (clean(item.label()).isEmpty() || item.label().length() > 60 || clean(item.value()).length() > 200
                || clean(item.remark()).length() > 300 || item.sortOrder() < 0 || item.sortOrder() > 9999)
            throw bad("请核对标签、值、排序和备注");
        try {
            if (existing == null) {
                db.update("INSERT INTO sys_dict_item(tenant_id,type_code,code,label,dict_value,sort_order,enabled,remark) VALUES (?,?,?,?,?,?,?,?)",
                        tenant, typeCode, code, item.label().strip(), item.value().strip(), item.sortOrder(), item.enabled(), clean(item.remark()));
            } else if (db.update("UPDATE sys_dict_item SET label=?,dict_value=?,sort_order=?,enabled=?,remark=? WHERE tenant_id=? AND type_code=? AND code=?",
                    item.label().strip(), item.value().strip(), item.sortOrder(), item.enabled(), clean(item.remark()), tenant, typeCode, code) != 1)
                throw conflict("记录已变化，请刷新列表");
        } catch (DuplicateKeyException e) { throw conflict("该字典类型下已使用此编码"); }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void removeItem(String typeCode, String code) {
        String tenant = access.require("dictionary", true).tenantId;
        access.lockTenant(tenant);
        if (db.update("DELETE FROM sys_dict_item WHERE tenant_id=? AND type_code=? AND code=?", tenant, typeCode, code) != 1)
            throw bad("字典项不存在");
    }
}
