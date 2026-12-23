CREATE TABLE sys_notice (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    title VARCHAR(120) NOT NULL,
    content TEXT NOT NULL,
    notice_type VARCHAR(16) NOT NULL,
    severity VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED',
    creator_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    published_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_notice_tenant_time (tenant_id, status, published_at),
    KEY idx_notice_creator (tenant_id, creator_id)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE sys_notice_recipient (
    tenant_id VARCHAR(40) NOT NULL,
    notice_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    read_at DATETIME(3),
    PRIMARY KEY (tenant_id, notice_id, user_id),
    KEY idx_notice_recipient_unread (tenant_id, user_id, is_read, notice_id),
    KEY idx_notice_recipient_user (tenant_id, user_id, notice_id)
) DEFAULT CHARSET=utf8mb4;
