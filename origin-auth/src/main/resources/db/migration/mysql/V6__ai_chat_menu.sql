INSERT INTO sys_menu_template (code, name, group_name, sort_order) VALUES
    ('ai-chat', '智能问答', 'AI 客服', 205)
ON DUPLICATE KEY UPDATE name = VALUES(name), group_name = VALUES(group_name), sort_order = VALUES(sort_order);

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin)
SELECT t.tenant_id, m.code, m.name, m.group_name, m.sort_order, TRUE
FROM sys_tenant t CROSS JOIN sys_menu_template m
WHERE m.code = 'ai-chat'
ON DUPLICATE KEY UPDATE name = VALUES(name), group_name = VALUES(group_name), sort_order = VALUES(sort_order);
