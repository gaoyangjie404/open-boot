package com.open.origin;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api/ai")
public class AiChatController {
    private final AiService service;

    public AiChatController(AiService service) {
        this.service = service;
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Audited("AI 客服对话")
    public StreamingResponseBody chat(@Valid @RequestBody AiService.ChatRequest request) {
        return service.streamChat(request.message(), request.conversationId());
    }
}
