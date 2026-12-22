package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AiSupportService {
    private final JdbcTemplate jdbc;

    public AiSupportService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Message(String id, String conversationId, String senderType, String senderName,
                          String content, String createdAt) {}
    public record Conversation(String id, String customer, String status, String reason,
                               String agent, String updatedAt) {}
    public record SocketIdentity(String tenantId, String conversationId, long userId, String senderType) {}
    private record Actor(long id, String tenant, String name, String role) {}

    @Transactional
    public String beginQuestion(String requestedId, String question) {
        Actor a = actor();
        // ids stay within the VARCHAR(64) column for every allowed tenant code length.
        String id = requestedId == null || requestedId.isBlank()
                ? a.tenant() + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20) : requestedId;
        if (!id.matches("[A-Za-z0-9_-]{1,64}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话编号格式无效");
        if (!id.startsWith(a.tenant() + "-")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话");
        var rows = jdbc.queryForList("SELECT customer_id,status FROM ai_conversation WHERE id=? AND tenant_id=?", id, a.tenant());
        if (rows.isEmpty()) jdbc.update("INSERT INTO ai_conversation(id,tenant_id,customer_id,status) VALUES(?,?,?,'AI')", id, a.tenant(), a.id());
        else {
            if (((Number) rows.getFirst().get("customer_id")).longValue() != a.id()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话");
            if (!"AI".equals(rows.getFirst().get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT, "该会话已转接人工客服");
        }
        jdbc.update("INSERT INTO ai_conversation_message(tenant_id,conversation_id,sender_id,sender_type,content) VALUES(?,?,?,'CUSTOMER',?)", a.tenant(), id, a.id(), question);
        jdbc.update("UPDATE ai_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=?", id, a.tenant());
        return id;
    }

    @Transactional
    public void saveAiReply(String tenant, String id, String reply) {
        if (reply == null || reply.isBlank()) return;
        jdbc.update("INSERT INTO ai_conversation_message(tenant_id,conversation_id,sender_type,content) VALUES(?,?,'AI',?)", tenant, id, reply);
        jdbc.update("UPDATE ai_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=? AND status='AI'", id, tenant);
    }

    @Transactional
    public void queueFromAi(String tenant, String id, String reason) {
        jdbc.update("UPDATE ai_conversation SET status='QUEUED',transfer_reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=? AND status='AI'", reason, id, tenant);
    }

    private Actor actor() {
        long id = StpUtil.getLoginIdAsLong();
        var rows = jdbc.query("SELECT id,tenant_id,username,role_code FROM sys_user WHERE id=? AND enabled=TRUE AND deleted=FALSE",
                (rs, n) -> new Actor(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        return rows.getFirst();
    }

    private boolean canServe(Actor a) {
        if ("ADMIN".equals(a.role())) return true;
        Integer allowed = jdbc.queryForObject(SERVE_GRANT, Integer.class, a.tenant(), a.role());
        return allowed != null && allowed > 0;
    }

    // A disabled role or a disabled menu withdraws the serving permission immediately.
    private static final String SERVE_GRANT = """
            SELECT COUNT(*) FROM sys_role_menu g
            JOIN sys_role r ON r.tenant_id=g.tenant_id AND r.code=g.role_code
            JOIN sys_menu m ON m.tenant_id=g.tenant_id AND m.code=g.menu_code
            WHERE g.tenant_id=? AND r.code=? AND m.code='ai-chat' AND r.enabled=TRUE AND m.enabled=TRUE AND g.can_write=TRUE
            """;

    private Map<String, Object> requireConversation(Actor a, String id) {
        var rows = jdbc.queryForList("SELECT id,tenant_id,customer_id,status,agent_id FROM ai_conversation WHERE id=? AND tenant_id=?", id, a.tenant());
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        Map<String, Object> row = rows.getFirst();
        if (!canServe(a) && ((Number) row.get("customer_id")).longValue() != a.id())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话");
        return row;
    }

    public List<Message> history(String id) {
        Actor a = actor(); requireConversation(a, id);
        return jdbc.query("SELECT m.id,m.conversation_id,m.sender_type,u.username,m.content,m.created_at FROM ai_conversation_message m LEFT JOIN sys_user u ON u.id=m.sender_id WHERE m.tenant_id=? AND m.conversation_id=? ORDER BY m.id",
                (rs, n) -> new Message(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant().toString()), a.tenant(), id);
    }

    @Transactional
    public String transfer(String id, String reason) {
        Actor a = actor();
        Map<String, Object> c = requireConversation(a, id);
        if (((Number) c.get("customer_id")).longValue() != a.id()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有提问人可以转接");
        jdbc.update("UPDATE ai_conversation SET status=CASE WHEN status='AI' THEN 'QUEUED' ELSE status END,transfer_reason=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=?", reason == null ? "客户请求人工客服" : reason.substring(0, Math.min(reason.length(), 120)), id, a.tenant());
        return status(id);
    }

    public String status(String id) {
        Actor a = actor(); requireConversation(a, id);
        return jdbc.queryForObject("SELECT status FROM ai_conversation WHERE id=? AND tenant_id=?", String.class, id, a.tenant());
    }

    public List<Conversation> queue() {
        Actor a = actor(); if (!canServe(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要客服维护权限");
        return jdbc.query("SELECT c.id,u.username,c.status,c.transfer_reason,agent.username,c.updated_at FROM ai_conversation c JOIN sys_user u ON u.id=c.customer_id LEFT JOIN sys_user agent ON agent.id=c.agent_id WHERE c.tenant_id=? AND (c.status='QUEUED' OR (c.status='ACTIVE' AND c.agent_id=?)) ORDER BY FIELD(c.status,'QUEUED','ACTIVE'),c.updated_at",
                (rs, n) -> new Conversation(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant().toString()), a.tenant(), a.id());
    }

    @Transactional
    public void claim(String id) {
        Actor a = actor(); if (!canServe(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要客服维护权限");
        requireConversation(a, id);
        int updated = jdbc.update("UPDATE ai_conversation SET status='ACTIVE',agent_id=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=? AND status IN ('QUEUED','ACTIVE') AND (agent_id IS NULL OR agent_id=?)", a.id(), id, a.tenant(), a.id());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "会话已由其他客服接待");
    }

    @Transactional
    public Message saveMessage(SocketIdentity identity, String content) {
        if (content == null || content.isBlank() || content.length() > 4000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "消息不能为空且不超过 4000 字符");
        var rows = jdbc.queryForList("SELECT customer_id,agent_id,status FROM ai_conversation WHERE id=? AND tenant_id=?", identity.conversationId(), identity.tenantId());
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        Map<String, Object> c = rows.getFirst();
        if (!"ACTIVE".equals(c.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT, "会话尚未接入或已结束");
        long expected = ((Number) ("CUSTOMER".equals(identity.senderType()) ? c.get("customer_id") : c.get("agent_id"))).longValue();
        if (expected != identity.userId()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权发送此会话消息");
        jdbc.update("INSERT INTO ai_conversation_message(tenant_id,conversation_id,sender_id,sender_type,content) VALUES(?,?,?,?,?)", identity.tenantId(), identity.conversationId(), identity.userId(), identity.senderType(), content.strip());
        jdbc.update("UPDATE ai_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=?", identity.conversationId(), identity.tenantId());
        return jdbc.queryForObject("SELECT m.id,m.conversation_id,m.sender_type,u.username,m.content,m.created_at FROM ai_conversation_message m JOIN sys_user u ON u.id=m.sender_id WHERE m.id=LAST_INSERT_ID() AND m.tenant_id=?", (rs, n) -> new Message(Long.toString(rs.getLong(1)), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getTimestamp(6).toInstant().toString()), identity.tenantId());
    }

    @Transactional
    public String issueTicket(String id) {
        Actor a = actor(); Map<String, Object> c = requireConversation(a, id);
        String sender = ((Number) c.get("customer_id")).longValue() == a.id() ? "CUSTOMER" : "AGENT";
        if (sender.equals("AGENT") && !canServe(a)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要客服维护权限");
        if (sender.equals("CUSTOMER") && "AI".equals(c.get("status"))) throw new ResponseStatusException(HttpStatus.CONFLICT, "请先转接人工客服");
        if (sender.equals("AGENT") && (c.get("agent_id") == null || ((Number) c.get("agent_id")).longValue() != a.id()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先领取此会话");
        String token = UUID.randomUUID().toString() + UUID.randomUUID();
        jdbc.update("DELETE FROM ai_support_ticket WHERE expires_at<CURRENT_TIMESTAMP(3)");
        jdbc.update("INSERT INTO ai_support_ticket(token_hash,tenant_id,conversation_id,user_id,expires_at) VALUES(?,?,?,?,?)", hash(token), a.tenant(), id, a.id(), java.sql.Timestamp.from(Instant.now().plusSeconds(60)));
        return token;
    }

    public SocketIdentity consumeTicket(String token) {
        if (token == null || token.length() > 80) return null;
        String key = hash(token);
        var rows = jdbc.query("SELECT tenant_id,conversation_id,user_id FROM ai_support_ticket WHERE token_hash=? AND expires_at>CURRENT_TIMESTAMP(3)", (rs, n) -> new SocketIdentity(rs.getString(1), rs.getString(2), rs.getLong(3), ""), key);
        if (rows.isEmpty()) return null;
        SocketIdentity ticket = rows.getFirst();
        int removed = jdbc.update("DELETE FROM ai_support_ticket WHERE token_hash=?", key);
        if (removed != 1) return null;
        var c = jdbc.queryForMap("SELECT customer_id,agent_id FROM ai_conversation WHERE id=? AND tenant_id=?", ticket.conversationId(), ticket.tenantId());
        String type = ((Number)c.get("customer_id")).longValue() == ticket.userId() ? "CUSTOMER" : "AGENT";
        if ("AGENT".equals(type) && !agentAllowed(ticket.userId(), ticket.tenantId())) return null;
        return new SocketIdentity(ticket.tenantId(), ticket.conversationId(), ticket.userId(), type);
    }

    private boolean agentAllowed(long id, String tenant) {
        String role = jdbc.queryForObject("SELECT role_code FROM sys_user WHERE id=? AND tenant_id=? AND enabled=TRUE AND deleted=FALSE", String.class, id, tenant);
        if (role == null) return false;
        if ("ADMIN".equals(role)) return true;
        Integer count = jdbc.queryForObject(SERVE_GRANT, Integer.class, tenant, role);
        return count != null && count > 0;
    }

    private String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
