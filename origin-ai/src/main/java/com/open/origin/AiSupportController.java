package com.open.origin;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai/support")
public class AiSupportController {
    private final AiSupportService service;
    public AiSupportController(AiSupportService service) { this.service = service; }

    @PostMapping("/{id}/transfer")
    @Audited("转接人工客服")
    public Map<String, String> transfer(@PathVariable String id, @RequestBody(required = false) Map<String, String> body) {
        return Map.of("status", service.transfer(id, body == null ? null : body.get("reason")));
    }

    @GetMapping("/{id}/messages")
    @Audited("查询客服会话记录")
    public List<AiSupportService.Message> messages(@PathVariable String id) { return service.history(id); }

    @GetMapping("/{id}/status")
    public Map<String, String> status(@PathVariable String id) { return Map.of("status", service.status(id)); }

    @PostMapping("/{id}/ticket")
    public Map<String, String> ticket(@PathVariable String id) { return Map.of("ticket", service.issueTicket(id)); }

    @GetMapping("/queue")
    @Audited("查询人工客服队列")
    public List<AiSupportService.Conversation> queue() { return service.queue(); }

    @PostMapping("/{id}/claim")
    @Audited("接待人工客服会话")
    public void claim(@PathVariable String id) { service.claim(id); }
}
