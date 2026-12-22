package com.open.origin;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/tenants")
public class TenantManagementController {
    private final TenantManagementService service;

    public TenantManagementController(TenantManagementService service) {
        this.service = service;
    }

    @GetMapping("/page")
    @Audited("分页查询租户")
    public TenantManagementService.Page page(@RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        return service.page(keyword, page, size);
    }

    @PostMapping
    @Audited("新增租户")
    public TenantManagementService.Tenant create(@RequestBody TenantManagementService.CreateInput input) {
        return service.create(input.tenantId(), input.tenantName());
    }
}
