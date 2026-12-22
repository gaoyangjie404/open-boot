package com.open.origin;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.ai.vectorstore.redis.autoconfigure.RedisVectorStoreProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

import java.util.List;

@Configuration
@ConditionalOnProperty(name = "spring.ai.vectorstore.redis.enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(RedisVectorStoreProperties.class)
public class AiVectorStoreConfiguration {

    @Bean(destroyMethod = "close")
    JedisPooled aiVectorJedis(JedisConnectionFactory connectionFactory) {
        var clientConfig = DefaultJedisClientConfig.builder()
                .ssl(connectionFactory.isUseSsl())
                .clientName(connectionFactory.getClientName())
                .timeoutMillis(connectionFactory.getTimeout())
                .password(connectionFactory.getPassword())
                .build();
        return new JedisPooled(
                new HostAndPort(connectionFactory.getHostName(), connectionFactory.getPort()), clientConfig);
    }

    @org.springframework.beans.factory.annotation.Value("${origin.ai.embedding.base-url:}")
    private String embeddingBaseUrl;

    @org.springframework.beans.factory.annotation.Value("${origin.ai.embedding.api-key:}")
    private String embeddingApiKey;

    @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.embedding.model:text-embedding-3-small}")
    private String embeddingModel;

    private static String normalizeBaseUrl(String url) {
        if (url == null || url.isBlank()) return url;
        String result = url.trim();
        String lower = result.toLowerCase();
        if (lower.endsWith("/embeddings")) result = result.substring(0, result.length() - 10);
        if (lower.endsWith("/chat/completions")) result = result.substring(0, result.length() - 17);
        if (lower.endsWith("/responses")) result = result.substring(0, result.length() - 10);
        while (result.length() > 0 && result.charAt(result.length() - 1) == '/')
            result = result.substring(0, result.length() - 1);
        return result;
    }

    @Bean
    @Primary
    @ConditionalOnProperty(name = "spring.ai.vectorstore.redis.enabled", havingValue = "true", matchIfMissing = true)
    EmbeddingModel embeddingModel(EmbeddingModel autoConfigured) {
        boolean hasUrl = embeddingBaseUrl != null && !embeddingBaseUrl.isBlank();
        boolean hasKey = embeddingApiKey != null && !embeddingApiKey.isBlank();
        if (!hasUrl && !hasKey) {
            return autoConfigured;
        }
        if (!hasUrl || !hasKey) {
            throw new IllegalStateException(
                    "Both OPENAI_EMBEDDING_BASE_URL and OPENAI_EMBEDDING_API_KEY must be configured together.");
        }
        String baseUrl = normalizeBaseUrl(embeddingBaseUrl);
        org.springframework.ai.openai.api.OpenAiApi api = org.springframework.ai.openai.api.OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(embeddingApiKey)
                .build();
        org.springframework.ai.openai.OpenAiEmbeddingOptions options = org.springframework.ai.openai.OpenAiEmbeddingOptions.builder()
                .model(embeddingModel)
                .build();
        return new org.springframework.ai.openai.OpenAiEmbeddingModel(
                api, org.springframework.ai.document.MetadataMode.EMBED, options);
    }

    @Bean(name = "originAiVectorStore")
    @Primary
    @ConditionalOnProperty(name = "spring.ai.vectorstore.redis.enabled", havingValue = "true", matchIfMissing = true)
    VectorStore originAiVectorStore(JedisPooled aiVectorJedis, EmbeddingModel embeddingModel,
                                   RedisVectorStoreProperties properties) {
        try {
            return RedisVectorStore.builder(aiVectorJedis, embeddingModel)
                    .indexName(properties.getIndexName())
                    .prefix(properties.getPrefix())
                    .initializeSchema(properties.isInitializeSchema())
                    .metadataFields(
                            RedisVectorStore.MetadataField.tag("tenantId"),
                            RedisVectorStore.MetadataField.tag("id"))
                    .build();
        } catch (Exception e) {
            System.err.println("WARNING: RedisVectorStore init failed (" + e.getMessage()
                    + "). AI indexing/search unavailable until embedding service is reachable.");
            return new DegradedVectorStore();
        }
    }

    static class DegradedVectorStore implements VectorStore {
        @Override public void add(List<Document> docs) {
            throw new IllegalStateException("向量索引未初始化，嵌入服务不可达");
        }
        @Override public List<Document> similaritySearch(SearchRequest req) {
            throw new IllegalStateException("向量索引未初始化，嵌入服务不可达");
        }
        @Override public void delete(List<String> ids) { }
        @Override public void delete(Filter.Expression expr) { }
    }
}
