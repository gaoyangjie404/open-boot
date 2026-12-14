package com.open.origin;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/users")
public class UserManagementController {
    private final UserManagementService service;

    public UserManagementController(UserManagementService service) { this.service = service; }

    @GetMapping("/scope")
    @Audited("查询用户管理范围")
    public UserManagementService.Scope scope() { return service.scope(); }

    @GetMapping("/options")
    public OrganizationService.Options options(@RequestParam String tenantId) { return service.options(tenantId); }

    @GetMapping("/page")
    @Audited("分页查询用户")
    public UserManagementService.Page page(@RequestParam(required=false) String tenantId,
            @RequestParam(defaultValue="") String keyword, @RequestParam(defaultValue="") String role,
            @RequestParam(required=false) Boolean enabled, @RequestParam(defaultValue="") String department,
            @RequestParam(defaultValue="") String job, @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="10") int size) {
        return service.page(tenantId, keyword, role, enabled, department, job, page, size);
    }

    @GetMapping("/{id}")
    @Audited("查看用户详情")
    public UserManagementService.View get(@PathVariable long id) { return service.get(id); }

    @PostMapping
    @Audited("新增用户")
    public UserManagementService.View create(@Valid @RequestBody UserManagementService.Save input) {
        return service.saveProfile(null, input);
    }

    @PutMapping("/{id}")
    @Audited("更新用户资料与租户绑定")
    public UserManagementService.View update(@PathVariable long id, @Valid @RequestBody UserManagementService.Save input) {
        return service.saveProfile(id, input);
    }

    @PutMapping("/{id}/password")
    @Audited("重置用户密码")
    public void reset(@PathVariable long id, @Valid @RequestBody UserManagementService.Reset input) {
        service.reset(id, input);
    }

    @DeleteMapping("/{id}")
    @Audited("删除用户")
    public void remove(@PathVariable long id, @RequestParam int revision) { service.remove(id, revision); }
}
