package com.open.origin;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AiEndpointsTest {
    @Test
    void responsesUsesExactlyOneApiPrefix() {
        for (String base : List.of("https://api.openai.com", "https://api.openai.com/", "https://api.openai.com/v1",
                "https://api.openai.com/v1/", "https://api.openai.com/v1/responses"))
            assertEquals("https://api.openai.com/v1/responses", AiEndpoints.responses(base));
        assertEquals("https://proxy.example/custom/responses", AiEndpoints.responses("https://proxy.example/custom/"));
    }

    @Test
    void sharedAndDedicatedEmbeddingConfigurationsSendToTheCorrectEndpoint() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var hits = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            if (!exchange.getRequestURI().getPath().equals("/v1/embeddings")) {
                exchange.sendResponseHeaders(404, -1); exchange.close(); return;
            }
            exchange.getRequestBody().readAllBytes();
            hits.incrementAndGet();
            byte[] body = "{\"object\":\"list\",\"model\":\"test\",\"data\":[{\"object\":\"embedding\",\"index\":0,\"embedding\":[0.1,0.2]}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body); exchange.close();
        });
        server.start();
        try {
            String host = "http://127.0.0.1:" + server.getAddress().getPort();
            for (boolean dedicated : List.of(false, true)) {
                for (String suffix : List.of("", "/v1", "/v1/", "/v1/embeddings")) {
                    var config = new AiVectorStoreConfiguration();
                    ReflectionTestUtils.setField(config, "sharedBaseUrl", host + suffix);
                    ReflectionTestUtils.setField(config, "sharedApiKey", "test-key");
                    ReflectionTestUtils.setField(config, "embeddingBaseUrl", dedicated ? host + suffix : "");
                    ReflectionTestUtils.setField(config, "embeddingApiKey", dedicated ? "test-key" : "");
                    ReflectionTestUtils.setField(config, "embeddingModel", "test-model");
                    assertEquals(2, config.embeddingModel().embed("test").length);
                }
            }
            assertEquals(8, hits.get());
        } finally { server.stop(0); }
    }
}
