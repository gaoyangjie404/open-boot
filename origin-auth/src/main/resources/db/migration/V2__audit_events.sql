CREATE TABLE sys_audit_event (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id VARCHAR(40),
    actor_id BIGINT,
    username VARCHAR(50),
    category VARCHAR(16) NOT NULL,
    action_name VARCHAR(48) NOT NULL,
    http_method VARCHAR(12) NOT NULL,
    route VARCHAR(160) NOT NULL,
    http_status INT NOT NULL,
    peer_ip VARCHAR(64) NOT NULL,
    browser_name VARCHAR(24) NOT NULL,
    os_name VARCHAR(24) NOT NULL,
    duration_ms BIGINT NOT NULL,
    occurred_ms BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL UNIQUE
) DEFAULT CHARSET=utf8mb4;

CREATE INDEX idx_audit_tenant_time ON sys_audit_event (tenant_id, category, occurred_ms, id);
CREATE INDEX idx_audit_actor ON sys_audit_event (tenant_id, category, username, id);
