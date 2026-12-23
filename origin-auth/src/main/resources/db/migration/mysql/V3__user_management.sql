CREATE TABLE sys_tenant (
    tenant_id VARCHAR(40) PRIMARY KEY,
    tenant_name VARCHAR(80) NOT NULL,
    managed_by BIGINT
) DEFAULT CHARSET=utf8mb4;

INSERT INTO sys_tenant (tenant_id, tenant_name)
SELECT DISTINCT tenant_id, tenant_id FROM sys_user;
INSERT INTO sys_tenant (tenant_id, tenant_name)
SELECT 'default', '默认租户' WHERE NOT EXISTS (SELECT 1 FROM sys_tenant WHERE tenant_id = 'default');
UPDATE sys_tenant SET tenant_name = '默认租户' WHERE tenant_id = 'default';

ALTER TABLE sys_user ADD COLUMN nickname VARCHAR(60) NOT NULL DEFAULT '';
ALTER TABLE sys_user ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE sys_user ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE sys_user ADD COLUMN tenant_manager BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE sys_user ADD COLUMN revision INT NOT NULL DEFAULT 0;
UPDATE sys_user SET tenant_manager = TRUE
WHERE tenant_id = 'default' AND username = 'admin' AND role_code = 'ADMIN';
CREATE INDEX idx_user_tenant_state ON sys_user (tenant_id, deleted, enabled, role_code);
CREATE INDEX idx_tenant_manager ON sys_tenant (managed_by);
