package com.open.origin;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
@EnableWebSocket
class AiSupportWebSocketConfig implements WebSocketConfigurer {
    private final AiSupportWebSocket handler;
    private final AiSupportService service;
    AiSupportWebSocketConfig(AiSupportWebSocket handler, AiSupportService service) { this.handler = handler; this.service = service; }

    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/ai/support").addInterceptors(new HandshakeInterceptor() {
            @Override public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                    WebSocketHandler wsHandler, Map<String, Object> attributes) {
                String query = request.getURI().getRawQuery();
                if (query == null) return false;
                String ticket = java.util.Arrays.stream(query.split("&"))
                        .filter(item -> item.startsWith("ticket="))
                        .map(item -> java.net.URLDecoder.decode(item.substring(7), java.nio.charset.StandardCharsets.UTF_8))
                        .findFirst().orElse(null);
                AiSupportService.SocketIdentity identity = service.consumeTicket(ticket);
                if (identity == null) return false;
                attributes.put("identity", identity);
                return true;
            }
            @Override public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                    WebSocketHandler wsHandler, Exception exception) { }
        }).setAllowedOriginPatterns("*");
    }
}

@Component
class AiSupportWebSocket extends TextWebSocketHandler {
    private final AiSupportService service;
    private final ObjectMapper json;
    private final Map<String, Set<WebSocketSession>> rooms = new ConcurrentHashMap<>();

    AiSupportWebSocket(AiSupportService service, ObjectMapper json) { this.service = service; this.json = json; }

    @Override public void afterConnectionEstablished(WebSocketSession session) {
        AiSupportService.SocketIdentity identity = identity(session);
        rooms.computeIfAbsent(identity.conversationId(), key -> ConcurrentHashMap.newKeySet()).add(session);
    }

    @Override protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        AiSupportService.SocketIdentity identity = identity(session);
        var incoming = json.readTree(message.getPayload());
        if (!"message".equals(incoming.path("type").asText())) return;
        AiSupportService.Message saved = service.saveMessage(identity, incoming.path("content").asText());
        TextMessage outgoing = new TextMessage(json.writeValueAsString(Map.of("type", "message", "message", saved)));
        for (WebSocketSession peer : rooms.getOrDefault(identity.conversationId(), Set.of())) {
            if (peer.isOpen()) synchronized (peer) { peer.sendMessage(outgoing); }
        }
    }

    @Override public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        AiSupportService.SocketIdentity identity = identity(session);
        Set<WebSocketSession> room = rooms.get(identity.conversationId());
        if (room != null) { room.remove(session); if (room.isEmpty()) rooms.remove(identity.conversationId(), room); }
    }

    private AiSupportService.SocketIdentity identity(WebSocketSession session) {
        return (AiSupportService.SocketIdentity) session.getAttributes().get("identity");
    }
}
