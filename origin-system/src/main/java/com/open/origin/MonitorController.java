package com.open.origin;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system/monitor")
public class MonitorController {
    private final MonitorService service;

    public MonitorController(MonitorService service) {
        this.service = service;
    }

    @GetMapping("/services")
    @Audited("查看服务监控")
    public MonitorService.Services services() {
        return service.services();
    }

    @GetMapping("/cache")
    @Audited("查看缓存监控")
    public MonitorService.Cache cache() {
        return service.cache();
    }
}
