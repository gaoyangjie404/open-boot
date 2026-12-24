package com.open.origin;

import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/system/settings")
public class SettingController {
    private final SettingService settings;
    private final AccessService access;

    public SettingController(SettingService settings, AccessService access) {
        this.settings = settings;
        this.access = access;
    }

    @GetMapping
    @Audited("查询参数配置")
    public List<SettingService.Setting> list() { return settings.list(); }

    @PostMapping
    @Audited("新增参数配置")
    public void create(@RequestBody SettingService.Setting item) { settings.save(null, item); }

    @PutMapping("/{code}")
    @Audited("修改参数配置")
    public void update(@PathVariable String code, @RequestBody SettingService.Setting item) { settings.save(code, item); }

    @DeleteMapping("/{code}")
    @Audited("删除参数配置")
    public void remove(@PathVariable String code, @RequestParam int revision) { settings.remove(code, revision); }
}
