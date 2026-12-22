CREATE TABLE ai_conversation (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    customer_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'AI',
    agent_id BIGINT NULL,
    transfer_reason VARCHAR(120) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    closed_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    KEY idx_ai_conversation_queue (tenant_id, status, updated_at),
    KEY idx_ai_conversation_customer (tenant_id, customer_id, updated_at)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE ai_conversation_message (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    conversation_id VARCHAR(64) NOT NULL,
    sender_id BIGINT NULL,
    sender_type VARCHAR(16) NOT NULL,
    content TEXT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_ai_message_history (tenant_id, conversation_id, id)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE ai_support_ticket (
    token_hash CHAR(64) NOT NULL,
    tenant_id VARCHAR(40) NOT NULL,
    conversation_id VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    PRIMARY KEY (token_hash),
    KEY idx_ai_ticket_expiry (expires_at)
) DEFAULT CHARSET=utf8mb4;
