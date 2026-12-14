package com.open.origin;

import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/system")
public class OrganizationController {
    private final OrganizationService organization;
    private final AccessService access;

    public OrganizationController(OrganizationService organization, AccessService access) {
        this.organization = organization;
        this.access = access;
    }

    @GetMapping("/access")
    public AccessService.Profile profile() { return access.profile(); }

    @GetMapping("/organization/{kind}")
    @Audited("查询组织与权限")
    public List<OrganizationService.Item> list(@PathVariable String kind) { return organization.list(kind); }

    @PostMapping("/organization/{kind}")
    @Audited("新增组织与权限")
    public void create(@PathVariable String kind, @RequestBody OrganizationService.Item item) {
        organization.save(kind,null,item);
    }

    @PutMapping("/organization/{kind}/{code}")
    @Audited("修改组织与权限")
    public void update(@PathVariable String kind, @PathVariable String code, @RequestBody OrganizationService.Item item) {
        organization.save(kind,code,item);
    }

    @DeleteMapping("/organization/{kind}/{code}")
    @Audited("删除组织与权限")
    public void remove(@PathVariable String kind, @PathVariable String code, @RequestParam int revision) {
        organization.remove(kind,code,revision);
    }
}
