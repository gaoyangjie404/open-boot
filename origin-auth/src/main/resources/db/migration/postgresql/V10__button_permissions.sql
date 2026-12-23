-- Button-level permissions: extend sys_menu with menu_type and permission_code.
-- Button-type menus use codes like "user:create"; access.can() checks them like any other menu.

ALTER TABLE sys_menu ADD COLUMN menu_type VARCHAR(16) NOT NULL DEFAULT 'MENU';
ALTER TABLE sys_menu ADD COLUMN permission_code VARCHAR(80) NULL;

-- Backfill: existing menus are all MENU type; permission_code defaults to code.
UPDATE sys_menu SET permission_code = code WHERE menu_type = 'MENU' AND permission_code IS NULL;

-- Insert button-type menus for every existing tenant.
INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'user:create', '新增用户', '系统管理', 210, TRUE, 'BUTTON', 'user:create' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'user:create');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'user:reset-password', '重置密码', '系统管理', 220, TRUE, 'BUTTON', 'user:reset-password' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'user:reset-password');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'user:delete', '删除用户', '系统管理', 230, TRUE, 'BUTTON', 'user:delete' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'user:delete');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'user:disable', '启停用户', '系统管理', 240, TRUE, 'BUTTON', 'user:disable' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'user:disable');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'user:bind-tenant', '改绑租户', '系统管理', 250, TRUE, 'BUTTON', 'user:bind-tenant' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'user:bind-tenant');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'tenant:create', '新增租户', '租户管理', 310, TRUE, 'BUTTON', 'tenant:create' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'tenant:create');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'tenant:delete', '删除租户', '租户管理', 320, TRUE, 'BUTTON', 'tenant:delete' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'tenant:delete');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'tenant:status', '启停租户', '租户管理', 330, TRUE, 'BUTTON', 'tenant:status' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'tenant:status');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'tenant:plan', '调整额度', '租户管理', 340, TRUE, 'BUTTON', 'tenant:plan' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'tenant:plan');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'notice:publish', '发布通知', '系统管理', 410, TRUE, 'BUTTON', 'notice:publish' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'notice:publish');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'notice:revoke', '撤回通知', '系统管理', 420, TRUE, 'BUTTON', 'notice:revoke' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'notice:revoke');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'ai:knowledge-manage', '知识库维护', 'AI 客服', 510, TRUE, 'BUTTON', 'ai:knowledge-manage' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'ai:knowledge-manage');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'ai:support-claim', '领取会话', 'AI 客服', 520, TRUE, 'BUTTON', 'ai:support-claim' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'ai:support-claim');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'audit:export', '导出日志', '日志审计', 610, TRUE, 'BUTTON', 'audit:export' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'audit:export');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'org:manage', '组织管理', '系统管理', 710, TRUE, 'BUTTON', 'org:manage' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'org:manage');

-- ADMIN role gets all button permissions automatically (AccessService grants ADMIN every menu).
INSERT INTO sys_role_menu (tenant_id, role_code, menu_code, can_write)
SELECT m.tenant_id, 'ADMIN', m.code, TRUE
FROM sys_menu m
WHERE m.menu_type = 'BUTTON'
  AND NOT EXISTS (
    SELECT 1 FROM sys_role_menu rm WHERE rm.tenant_id = m.tenant_id AND rm.role_code = 'ADMIN' AND rm.menu_code = m.code
  );
