package com.open.origin;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem("""
                    你是 Origin 平台的 AI 客服助手。请根据知识库内容回答用户问题。
                    如果知识库中没有相关信息，请诚实地告知用户你不知道，
                    不要编造答案。回答使用中文，简洁明了。
                    """)
                .build();
    }
}
