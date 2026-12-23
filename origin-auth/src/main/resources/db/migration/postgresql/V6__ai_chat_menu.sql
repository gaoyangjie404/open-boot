INSERT INTO sys_menu_template (code, name, group_name, sort_order)
SELECT 'ai-chat', '智能问答', 'AI 客服', 205
WHERE NOT EXISTS (SELECT 1 FROM sys_menu_template WHERE code = 'ai-chat');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin)
SELECT t.tenant_id, 'ai-chat', '智能问答', 'AI 客服', 205, TRUE
FROM sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = t.tenant_id AND m.code = 'ai-chat');
