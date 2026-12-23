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

    @GetMapping("/current")
    @Audited("查询当前租户")
    public TenantManagementService.Detail current() {
        return service.current();
    }

    @GetMapping("/{tenantId}")
    @Audited("查询租户详情")
    public TenantManagementService.Detail get(@PathVariable String tenantId) {
        return service.get(tenantId);
    }

    @PutMapping("/{tenantId}")
    @Audited("修改租户")
    public TenantManagementService.Detail update(@PathVariable String tenantId,
            @RequestBody TenantManagementService.UpdateInput input) {
        return service.update(tenantId, input.tenantName());
    }

    @DeleteMapping("/{tenantId}")
    @Audited("删除租户")
    public void delete(@PathVariable String tenantId) {
        service.delete(tenantId);
    }

    @PutMapping("/{tenantId}/status")
    @Audited("启停租户")
    public TenantManagementService.Detail status(@PathVariable String tenantId,
            @RequestBody TenantManagementService.StatusInput input) {
        return service.updateStatus(tenantId, input.status());
    }

    @PutMapping("/{tenantId}/plan")
    @Audited("调整租户额度")
    public TenantManagementService.Detail plan(@PathVariable String tenantId,
            @RequestBody TenantManagementService.PlanInput input) {
        return service.updatePlan(tenantId, input.expiresAt(), input.maxUsers());
    }
}
