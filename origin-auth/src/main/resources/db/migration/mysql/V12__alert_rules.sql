CREATE TABLE sys_alert_rule (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    name VARCHAR(120) NOT NULL,
    metric VARCHAR(40) NOT NULL,
    operator VARCHAR(4) NOT NULL,
    threshold DOUBLE NOT NULL,
    severity VARCHAR(16) NOT NULL DEFAULT 'WARNING',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    revision INT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_alert_rule_tenant_name (tenant_id, name)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_alert_event (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    rule_id BIGINT NOT NULL,
    metric VARCHAR(40) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    message VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'FIRING',
    fired_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    resolved_at DATETIME(3),
    PRIMARY KEY (id),
    KEY idx_alert_event_tenant_status (tenant_id, status, fired_at),
    KEY idx_alert_event_rule (rule_id, status)
) DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'alerts', '告警规则', '系统监控', 850, TRUE, 'MENU', 'alerts' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'alerts');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'alert:manage', '维护告警', '系统监控', 860, TRUE, 'BUTTON', 'alert:manage' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'alert:manage');

INSERT INTO sys_role_menu (tenant_id, role_code, menu_code, can_write)
SELECT m.tenant_id, 'ADMIN', m.code, TRUE
FROM sys_menu m
WHERE m.menu_type = 'BUTTON' AND m.code LIKE 'alert:%'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.tenant_id = m.tenant_id AND rm.role_code = 'ADMIN' AND rm.menu_code = m.code);

INSERT INTO sys_role_menu (tenant_id, role_code, menu_code, can_write)
SELECT m.tenant_id, 'ADMIN', 'alerts', TRUE
FROM sys_menu m
WHERE m.menu_type = 'MENU' AND m.code = 'alerts'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.tenant_id = m.tenant_id AND rm.role_code = 'ADMIN' AND rm.menu_code = m.code);
