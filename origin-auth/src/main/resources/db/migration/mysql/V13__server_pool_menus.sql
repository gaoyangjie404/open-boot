INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'server', '服务器资源', '系统监控', 195, TRUE, 'MENU', 'server' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'server');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'pool', '连接池', '系统监控', 205, TRUE, 'MENU', 'pool' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'pool');

INSERT INTO sys_role_menu (tenant_id, role_code, menu_code, can_write)
SELECT m.tenant_id, 'ADMIN', m.code, FALSE
FROM sys_menu m
WHERE m.menu_type = 'MENU' AND m.code IN ('server', 'pool')
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.tenant_id = m.tenant_id AND rm.role_code = 'ADMIN' AND rm.menu_code = m.code);
