CREATE TABLE sys_user (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    username VARCHAR(50) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role_code VARCHAR(24) NOT NULL,
    UNIQUE (tenant_id, username)
) DEFAULT CHARSET=utf8mb4;
