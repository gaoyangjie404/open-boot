package com.open.origin;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/** CRUD, enable/disable, manual run and execution logs for tenant scheduled jobs. */
@RestController
@RequestMapping("/api/system/jobs")
public class JobController {
    private final JobService service;

    public JobController(JobService service) {
        this.service = service;
    }

    @GetMapping("/page")
    public JobService.JobPage page(@RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "10") int size,
                                   @RequestParam(required = false) String keyword) {
        return service.page(page, size, keyword);
    }

    @GetMapping("/{id}/logs")
    public JobService.LogPage logs(@PathVariable long id,
                                   @RequestParam(defaultValue = "1") int page,
                                   @RequestParam(defaultValue = "10") int size) {
        return service.logs(id, page, size);
    }

    @PostMapping
    @Audited("新增定时任务")
    public long create(@Valid @RequestBody JobService.Save input) {
        return service.save(0, input, 0);
    }

    @PutMapping("/{id}")
    @Audited("更新定时任务")
    public void update(@PathVariable long id, @Valid @RequestBody JobService.Save input,
                       @RequestParam(defaultValue = "0") int revision) {
        service.save(id, input, revision);
    }

    @PutMapping("/{id}/status")
    @Audited("启停定时任务")
    public void status(@PathVariable long id, @RequestParam boolean enabled) {
        service.setEnabled(id, enabled);
    }

    @PostMapping("/{id}/run")
    @Audited("立即执行定时任务")
    public void runNow(@PathVariable long id) {
        service.runNow(id);
    }

    @DeleteMapping("/{id}")
    @Audited("删除定时任务")
    public void delete(@PathVariable long id, @RequestParam(defaultValue = "0") int revision) {
        service.delete(id, revision);
    }
}
