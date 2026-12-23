ALTER TABLE sys_tenant ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ENABLED';
ALTER TABLE sys_tenant ADD COLUMN expires_at BIGINT NULL;
ALTER TABLE sys_tenant ADD COLUMN max_users INT NULL;

ALTER TABLE sys_user ADD COLUMN last_login_at BIGINT NOT NULL DEFAULT 0;

-- Login failures are counted per tenant and username; locked_until is an epoch in milliseconds.
CREATE TABLE sys_login_guard (
    tenant_id VARCHAR(40) NOT NULL,
    username VARCHAR(50) NOT NULL,
    fail_count INT NOT NULL DEFAULT 0,
    locked_until BIGINT NOT NULL DEFAULT 0,
    updated_at BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id, username)
) DEFAULT CHARSET=utf8mb4;
