CREATE TABLE sys_scheduled_job (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    name VARCHAR(120) NOT NULL,
    cron_expr VARCHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    status VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    last_run_at DATETIME(3),
    last_run_status VARCHAR(16),
    next_run_at DATETIME(3),
    creator_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_scheduled_job_tenant (tenant_id, enabled, next_run_at),
    KEY idx_scheduled_job_next (enabled, next_run_at)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_scheduled_job_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    job_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    message VARCHAR(500) NOT NULL DEFAULT '',
    started_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    finished_at DATETIME(3),
    PRIMARY KEY (id),
    KEY idx_scheduled_job_log_job (job_id, started_at)
) DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'task:create', '新增任务', '系统监控', 810, TRUE, 'BUTTON', 'task:create' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'task:create');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'task:run', '立即执行', '系统监控', 820, TRUE, 'BUTTON', 'task:run' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'task:run');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'task:status', '启停任务', '系统监控', 830, TRUE, 'BUTTON', 'task:status' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'task:status');

INSERT INTO sys_menu (tenant_id, code, name, group_name, sort_order, builtin, menu_type, permission_code)
SELECT tenant_id, 'task:delete', '删除任务', '系统监控', 840, TRUE, 'BUTTON', 'task:delete' FROM sys_tenant
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.tenant_id = sys_tenant.tenant_id AND m.code = 'task:delete');

INSERT INTO sys_role_menu (tenant_id, role_code, menu_code, can_write)
SELECT m.tenant_id, 'ADMIN', m.code, TRUE
FROM sys_menu m
WHERE m.menu_type = 'BUTTON' AND m.code LIKE 'task:%'
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.tenant_id = m.tenant_id AND rm.role_code = 'ADMIN' AND rm.menu_code = m.code);
