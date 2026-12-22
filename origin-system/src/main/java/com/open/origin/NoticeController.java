package com.open.origin;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/notices")
public class NoticeController {
    private final NoticeService service;

    public NoticeController(NoticeService service) { this.service = service; }

    @GetMapping("/unread-count")
    public int unreadCount() { return service.unreadCount(); }

    @GetMapping("/inbox")
    public NoticeService.Page inbox(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="10") int size, @RequestParam(defaultValue="") String type,
            @RequestParam(defaultValue="false") boolean unreadOnly) {
        return service.inbox(page, size, type, unreadOnly);
    }

    @PutMapping("/{id}/read")
    public void read(@PathVariable long id) { service.markRead(id); }

    @PutMapping("/read-all")
    public void readAll() { service.markAllRead(); }

    @GetMapping("/audience")
    @Audited("查询通知接收范围")
    public NoticeService.Audience audience() { return service.audience(); }

    @GetMapping("/admin/page")
    @Audited("查询通知公告")
    public NoticeService.Page adminPage(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="10") int size, @RequestParam(defaultValue="") String keyword,
            @RequestParam(defaultValue="") String type) {
        return service.adminPage(page, size, keyword, type);
    }

    @PostMapping
    @Audited("发布通知公告")
    public String publish(@Valid @RequestBody NoticeService.Publish input) { return service.publish(input); }

    @PutMapping("/{id}/revoke")
    @Audited("撤回通知公告")
    public void revoke(@PathVariable long id) { service.revoke(id); }
}
