CREATE TABLE ai_knowledge (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(40) NOT NULL,
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    INDEX idx_ai_knowledge_tenant (tenant_id, deleted, enabled)
) DEFAULT CHARSET=utf8mb4;
