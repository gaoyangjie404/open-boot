package com.open.origin;

import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/system/online")
public class OnlineUserController {
    private final OnlineUserService service;

    public OnlineUserController(OnlineUserService service) { this.service = service; }

    @GetMapping
    public List<OnlineUserService.View> list(@RequestParam(required = false) String keyword) {
        return service.list(keyword);
    }

    @DeleteMapping("/{id}")
    @Audited("强制下线")
    public void kick(@PathVariable long id) {
        service.kick(id);
    }
}
