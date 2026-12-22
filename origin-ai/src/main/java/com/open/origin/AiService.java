package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AiService {
    private static final System.Logger LOG = System.getLogger(AiService.class.getName());
    private static final Set<String> MESSAGES_WITHOUT_KNOWLEDGE_LOOKUP = Set.of(
            "你好", "你好啊", "你好呀", "您好", "您好啊", "您好呀", "嗨", "嗨呀", "哈喽",
            "早安", "早上好", "下午好", "晚上好", "晚安", "在吗",
            "谢谢", "谢谢你", "多谢", "感谢", "不客气", "再见",
            "hello", "hi", "hey", "goodmorning", "goodafternoon", "goodevening",
            "thanks", "thankyou", "yourewelcome", "bye", "goodbye");

    private final AiKnowledgeMapper knowledge;
    private final JdbcTemplate jdbc;
    private final ChatClient chatClient;
    private final VectorStore vectorStore;
    private final ObjectMapper json;
    private final String openAiBaseUrl;
    private final String openAiApiKey;
    private final String openAiModel;
    private final AiSupportService support;
    private final double handoffSimilarityThreshold;

    public AiService(AiKnowledgeMapper knowledge, JdbcTemplate jdbc, ChatClient chatClient,
                     VectorStore vectorStore, ObjectMapper json,
                     AiSupportService support,
                     @Value("${origin.ai.handoff.similarity-threshold:0.3}") double handoffSimilarityThreshold,
                     @Value("${spring.ai.openai.base-url}") String openAiBaseUrl,
                     @Value("${spring.ai.openai.api-key}") String openAiApiKey,
                     @Value("${spring.ai.openai.chat.model}") String openAiModel) {
        this.knowledge = knowledge;
        this.jdbc = jdbc;
        this.chatClient = chatClient;
        this.vectorStore = vectorStore;
        this.json = json;
        this.support = support;
        this.handoffSimilarityThreshold = handoffSimilarityThreshold;
        this.openAiBaseUrl = openAiBaseUrl;
        this.openAiApiKey = openAiApiKey;
        this.openAiModel = openAiModel;
    }

    public record View(String id, String tenantId, String title, String content,
                       boolean enabled, int revision) {}

    public record ChatReply(String reply, String conversationId, List<String> sources) {}

    public record ChatRequest(String message, String conversationId) {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record Actor(Long id, String tenantId, String roleCode) {}

    private Actor requireActor() {
        Long id = StpUtil.getLoginIdAsLong();
        try {
            var rows = jdbc.query("SELECT id, tenant_id, role_code FROM sys_user WHERE id = ? AND enabled = TRUE AND deleted = FALSE",
                    (rs, i) -> new Actor(rs.getLong(1), rs.getString(2), rs.getString(3)), id);
            if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
            return rows.getFirst();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        }
    }

    private boolean isAdmin(String roleCode) {
        return "ADMIN".equals(roleCode);
    }

    private boolean hasMenu(String tenant, String roleCode, String menu, boolean write) {
        if (isAdmin(roleCode)) {
            try {
                Integer count = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sys_menu WHERE tenant_id=? AND code=? AND enabled=FALSE",
                        Integer.class, tenant, menu);
                return count == null || count == 0;
            } catch (Exception e) { return true; }
        }
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_role_menu g " +
                    "JOIN sys_role r ON r.tenant_id=g.tenant_id AND r.code=g.role_code " +
                    "JOIN sys_menu m ON m.tenant_id=g.tenant_id AND m.code=g.menu_code " +
                    "WHERE g.tenant_id=? AND r.code=? AND m.code=? AND r.enabled=TRUE AND m.enabled=TRUE " +
                    "AND (g.can_write=TRUE OR ?=FALSE)",
                    Integer.class, tenant, roleCode, menu, write);
            return count != null && count > 0;
        } catch (Exception e) { return false; }
    }

    private String currentTenant(boolean write) {
        Actor actor = requireActor();
        if (!hasMenu(actor.tenantId(), actor.roleCode(), "ai-chat", write))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前角色无此权限");
        return actor.tenantId();
    }

    public List<View> listKnowledge() {
        String tenant = currentTenant(false);
        var query = new QueryWrapper<AiKnowledge>()
                .eq("tenant_id", tenant).eq("deleted", false)
                .orderByDesc("id");
        return knowledge.selectList(query).stream()
                .map(k -> view(k))
                .toList();
    }

    @Transactional
    public View createKnowledge(String title, String content) {
        String tenant = currentTenant(true);
        if (title == null || title.isBlank() || title.length() > 200)
            throw bad("标题不能为空且不超过 200 字符");
        if (content == null || content.isBlank() || content.length() > 10000)
            throw bad("内容不能为空且不超过 10000 字符");

        AiKnowledge k = new AiKnowledge();
        k.tenantId = tenant;
        k.title = title.strip();
        k.content = content.strip();
        knowledge.insert(k);
        indexKnowledge(k);
        return view(k);
    }

    @Transactional
    public View updateKnowledge(Long id, String title, String content, Boolean enabled) {
        String tenant = currentTenant(true);
        AiKnowledge k = target(tenant, id);
        if (title != null) {
            if (title.isBlank() || title.length() > 200) throw bad("标题不能为空且不超过 200 字符");
            k.title = title.strip();
        }
        if (content != null) {
            if (content.isBlank() || content.length() > 10000) throw bad("内容不能为空且不超过 10000 字符");
            k.content = content.strip();
        }
        if (enabled != null) k.enabled = enabled;
        k.revision++;
        knowledge.updateById(k);
        reindex(k);
        return view(k);
    }

    @Transactional
    public void deleteKnowledge(Long id) {
        String tenant = currentTenant(true);
        AiKnowledge k = target(tenant, id);
        k.enabled = false;
        k.deleted = true;
        k.content = "";
        k.title = "~" + UUID.randomUUID();
        k.revision++;
        knowledge.updateById(k);
        removeFromIndex(k);
    }

    @Transactional
    public void reindexKnowledge(Long id) {
        String tenant = currentTenant(true);
        AiKnowledge k = target(tenant, id);
        if (!k.enabled) throw bad("已停用的知识不能重新索引");
        reindex(k);
    }

    public ChatReply chat(String message, String conversationId) {
        String tenant = currentTenant(false);
        if (message == null || message.isBlank() || message.length() > 2000)
            throw bad("问题不能为空且不超过 2000 字符");

        String convId = conversationId == null || conversationId.isBlank()
                ? tenant + "-" + UUID.randomUUID() : conversationId;

        boolean lookupKnowledge = shouldLookupKnowledge(message);
        List<String> contextDocs = lookupKnowledge ? retrieveContext(message, tenant) : List.of();
        List<String> sources = new ArrayList<>();

        String systemPrompt = """
                你是 Origin 平台的 AI 客服助手。问候、感谢等日常闲聊请自然简洁地回应。
                对于业务问题，优先依据提供的知识库内容回答；没有相关信息时请诚实告知用户，不要编造答案。回答使用中文，简洁明了。
                """;

        String userPrompt;
        if (contextDocs.isEmpty()) {
            userPrompt = "用户问题：" + message;
            if (lookupKnowledge) userPrompt += "\n\n（知识库中无相关内容，请直接回答或告知不知道）";
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("知识库内容：\n");
            for (int i = 0; i < contextDocs.size(); i++) {
                sb.append(i + 1).append(". ").append(contextDocs.get(i)).append("\n");
            }
            sb.append("\n用户问题：").append(message);
            userPrompt = sb.toString();
            for (String doc : contextDocs) {
                if (doc.length() > 50) sources.add(doc.substring(0, 50) + "…");
                else sources.add(doc);
            }
        }

        String reply;
        try {
            reply = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AI 服务暂不可用，请稍后重试");
        }

        return new ChatReply(reply, convId, sources);
    }

    public StreamingResponseBody streamChat(String message, String conversationId) {
        String tenant = currentTenant(false);
        if (message == null || message.isBlank() || message.length() > 2000)
            throw bad("问题不能为空且不超过 2000 字符");

        String convId = support.beginQuestion(conversationId, message);
        boolean lookupKnowledge = shouldLookupKnowledge(message);
        List<String> contextDocs = lookupKnowledge ? retrieveContext(message, tenant) : List.of();
        List<String> sources = contextDocs.stream()
                .map(doc -> doc.length() > 50 ? doc.substring(0, 50) + "…" : doc)
                .toList();
        String system = "你是 Origin 平台的 AI 客服助手。问候、感谢等日常闲聊请自然简洁地回应。"
                + "对于业务问题，优先依据提供的知识库内容回答；没有相关信息时请诚实告知用户，不要编造答案。回答使用中文，简洁明了。";
        StringBuilder input = new StringBuilder();
        if (!contextDocs.isEmpty()) {
            input.append("知识库内容：\n");
            for (int i = 0; i < contextDocs.size(); i++)
                input.append(i + 1).append(". ").append(contextDocs.get(i)).append('\n');
            input.append('\n');
        }
        input.append("用户问题：").append(message);
        if (lookupKnowledge && contextDocs.isEmpty()) {
            input.append("\n\n（知识库中无相关内容，请基于通用知识谨慎回答；不要声称答案来自知识库，不确定时请明确说明）");
        }

        return output -> {
            try {
                writeEvent(output, "meta", Map.of("conversationId", convId, "sources", sources));
                output.flush();
                StringBuilder completeReply = new StringBuilder();
                Map<String, Object> payload = Map.of(
                        "model", openAiModel,
                        "instructions", system,
                        "input", input.toString(),
                        "stream", true);
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(openAiBaseUrl.replaceAll("/+$", "") + "/responses"))
                        .timeout(Duration.ofSeconds(120))
                        .header("Authorization", "Bearer " + openAiApiKey)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                        .build();
                HttpResponse<java.io.InputStream> response = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(15))
                        .build()
                        .send(request, HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    writeEvent(output, "error", Map.of("message", "AI 服务请求失败（HTTP " + response.statusCode() + "）"));
                    output.flush();
                    return;
                }
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("data:")) continue;
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        JsonNode event = json.readTree(data);
                        if ("response.output_text.delta".equals(event.path("type").asText())) {
                            String delta = event.path("delta").asText("");
                            if (!delta.isEmpty()) {
                                completeReply.append(delta);
                                writeEvent(output, "delta", Map.of("text", delta));
                                output.flush();
                            }
                        } else if ("response.failed".equals(event.path("type").asText())) {
                            writeEvent(output, "error", Map.of("message", "AI 生成失败，请稍后重试"));
                            output.flush();
                            return;
                        }
                    }
                }
                support.saveAiReply(tenant, convId, completeReply.toString());
                writeEvent(output, "done", Map.of());
                output.flush();
            } catch (Exception e) {
                try {
                    writeEvent(output, "error", Map.of("message", "AI 服务暂不可用，请稍后重试"));
                    output.flush();
                } catch (Exception ignored) { }
            }
        };
    }

    private void writeEvent(java.io.OutputStream output, String event, Object data) throws Exception {
        output.write(("event: " + event + "\ndata: " + json.writeValueAsString(data) + "\n\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    private boolean shouldLookupKnowledge(String message) {
        String normalized = message.toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{P}\\p{Z}\\s]+", "");
        return !MESSAGES_WITHOUT_KNOWLEDGE_LOOKUP.contains(normalized);
    }

    private List<String> retrieveContext(String query, String tenant) {
        try {
            var results = vectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(query)
                            .topK(5)
                            .similarityThreshold(handoffSimilarityThreshold)
                            .filterExpression("tenantId == '" + tenant + "'")
                            .build());
            List<String> docs = new ArrayList<>();
            for (Document doc : results) {
                docs.add(doc.getText());
            }
            return docs;
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "AI vector search failed", e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "知识检索暂不可用，请稍后重试（嵌入服务可能未配置或不可达）");
        }
    }

    /**
     * Index a knowledge entry into the vector store.
     * Failures are NOT silently swallowed — they propagate as 500 so the caller
     * knows the entry was saved but not yet searchable.
     */
    private void indexKnowledge(AiKnowledge k) {
        if (!k.enabled) return;
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("tenantId", k.tenantId);
        metadata.put("title", k.title);
        metadata.put("id", k.id.toString());
        Document doc = new Document(k.content, metadata);
        try {
            vectorStore.add(List.of(doc));
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Knowledge indexing failed for id=" + k.id, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "知识已保存，但向量索引建立失败，请检查嵌入服务配置后重新索引");
        }
    }

    private void reindex(AiKnowledge k) {
        removeFromIndex(k);
        indexKnowledge(k);
    }

    private void removeFromIndex(AiKnowledge k) {
        try {
            var existing = vectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(k.title + " " + k.content.substring(0, Math.min(100, k.content.length())))
                            .topK(1)
                            .filterExpression("tenantId == '" + k.tenantId + "' AND id == '" + k.id + "'")
                            .build());
            if (!existing.isEmpty()) {
                vectorStore.delete(List.of(existing.getFirst().getId()));
            }
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Knowledge removal from index failed for id=" + k.id, e);
        }
    }

    private AiKnowledge target(String tenant, Long id) {
        AiKnowledge k = knowledge.selectOne(new QueryWrapper<AiKnowledge>()
                .eq("tenant_id", tenant).eq("id", id).eq("deleted", false));
        if (k == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识不存在");
        return k;
    }

    private View view(AiKnowledge k) {
        return new View(k.id.toString(), k.tenantId, k.title, k.content, k.enabled, k.revision);
    }
}
