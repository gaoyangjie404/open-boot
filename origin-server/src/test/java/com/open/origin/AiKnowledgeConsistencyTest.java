package com.open.origin;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = OriginApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:knowledge-consistency;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.password=test", "origin.database.type=postgresql", "spring.flyway.locations=classpath:db/migration/postgresql", "spring.flyway.validate-on-migrate=false", "spring.data.redis.password=test",
        "ORIGIN_ADMIN_PASSWORD=knowledge-consistency-secret"
})
@Import(AiTestConfig.class)
class AiKnowledgeConsistencyTest {
    @Autowired AiService service;
    @Autowired AiKnowledgeMapper knowledge;
    @Autowired AccountMapper accounts;
    @Autowired VectorStore vectors;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach void cleanMock() { reset(vectors); }

    private AiKnowledge entry() {
        var row = new AiKnowledge();
        row.tenantId = "default"; row.title = "Previous title"; row.content = "Previous answer";
        knowledge.insert(row);
        return row;
    }

    @Test
    void failedEmbeddingRestoresDatabaseAndMatchingVector() {
        var row = entry();
        doThrow(new IllegalStateException("embedding unavailable")).doNothing().when(vectors).add(anyList());
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            assertThrows(ResponseStatusException.class, () -> service.updateKnowledge(row.id, "New title", "New answer", null));
        }
        var restored = knowledge.selectById(row.id);
        assertEquals(row.content, restored.content);
        assertEquals(row.title, restored.title);
        assertEquals(2, restored.revision);
        var order = inOrder(vectors);
        order.verify(vectors).delete(any(Filter.Expression.class));
        order.verify(vectors).add(argThat(d -> d.getFirst().getText().equals("New answer")));
        order.verify(vectors).delete(any(Filter.Expression.class));
        order.verify(vectors).add(argThat(d -> d.getFirst().getText().equals(restored.content)
                && d.getFirst().getMetadata().get("revision").equals(restored.revision)));
    }

    @Test
    void failedRemovalRestoresRowAndRejectsOldVectorVersion() {
        var row = entry();
        doThrow(new IllegalStateException("redis unavailable")).when(vectors).delete(any(Filter.Expression.class));
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            assertThrows(ResponseStatusException.class, () -> service.updateKnowledge(row.id, null, "New answer", null));
        }
        assertEquals(row.content, knowledge.selectById(row.id).content);
        when(vectors.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(new Document(row.content,
                Map.of("id", row.id.toString(), "title", row.title, "revision", 0))));
        List<Document> hits = ReflectionTestUtils.invokeMethod(service, "retrieveContext", "question", "default");
        assertTrue(hits.isEmpty());
    }

    @Test
    void compensationDoesNotOverwriteANewerEdit() {
        var row = entry();
        doAnswer(call -> {
            jdbc.update("UPDATE ai_knowledge SET content='Concurrent answer',revision=revision+1 WHERE id=?", row.id);
            throw new IllegalStateException("embedding unavailable");
        }).when(vectors).add(anyList());
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            assertThrows(ResponseStatusException.class, () -> service.updateKnowledge(row.id, null, "New answer", null));
        }
        assertEquals("Concurrent answer", knowledge.selectById(row.id).content);
        verify(vectors, times(1)).add(anyList());
    }

    @Test
    void reindexDeletesOldVectorsAndReusesDocumentId() {
        var row = entry();
        try (var token = mockStatic(StpUtil.class)) {
            token.when(StpUtil::getLoginIdAsLong).thenReturn(accounts.find("default", "admin").id);
            service.reindexKnowledge(row.id);
            service.reindexKnowledge(row.id);
        }
        var order = inOrder(vectors);
        for (int i = 0; i < 2; i++) {
            order.verify(vectors).delete(any(Filter.Expression.class));
            order.verify(vectors).add(argThat(d -> d.getFirst().getId().equals("default:" + row.id + ":0")));
        }
    }

    @Test
    void staleTextIsRejectedAndMatchingLegacyVectorsAreDeduplicated() {
        var row = entry();
        var live = new Document(row.content, Map.of("id", row.id.toString(), "title", row.title));
        var stale = new Document("Obsolete answer", live.getMetadata());
        when(vectors.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(stale, live, live));
        List<Document> hits = ReflectionTestUtils.invokeMethod(service, "retrieveContext", "question", "default");
        assertEquals(List.of(live), hits);
    }
}
