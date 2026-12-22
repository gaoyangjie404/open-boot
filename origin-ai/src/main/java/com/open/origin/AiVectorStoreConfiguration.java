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

    @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.base-url}")
    private String sharedBaseUrl;

    @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.api-key}")
    private String sharedApiKey;

    @org.springframework.beans.factory.annotation.Value("${spring.ai.openai.embedding.model:text-embedding-3-small}")
    private String embeddingModel;

    @Bean
    @Primary
    @ConditionalOnProperty(name = "spring.ai.vectorstore.redis.enabled", havingValue = "true", matchIfMissing = true)
    org.springframework.ai.openai.OpenAiEmbeddingModel embeddingModel() {
        boolean hasUrl = embeddingBaseUrl != null && !embeddingBaseUrl.isBlank();
        boolean hasKey = embeddingApiKey != null && !embeddingApiKey.isBlank();
        if (hasUrl != hasKey) {
            throw new IllegalStateException(
                    "Both OPENAI_EMBEDDING_BASE_URL and OPENAI_EMBEDDING_API_KEY must be configured together.");
        }
        String baseUrl = AiEndpoints.apiBase(hasUrl ? embeddingBaseUrl : sharedBaseUrl);
        org.springframework.ai.openai.api.OpenAiApi api = org.springframework.ai.openai.api.OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(hasKey ? embeddingApiKey : sharedApiKey)
                .embeddingsPath("/embeddings")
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
