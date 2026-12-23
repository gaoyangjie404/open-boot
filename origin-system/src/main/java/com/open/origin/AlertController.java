package com.open.origin;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/** Alert rule management and alert event history. */
@RestController
@RequestMapping("/api/system/alerts")
public class AlertController {
    private final AlertService service;

    public AlertController(AlertService service) {
        this.service = service;
    }

    @GetMapping("/rules/page")
    public AlertService.RulePage rules(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "10") int size,
                                       @RequestParam(required = false) String keyword) {
        return service.page(page, size, keyword);
    }

    @GetMapping("/rules/{id}")
    public AlertService.Rule rule(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping("/rules")
    @Audited("新增告警规则")
    public long create(@Valid @RequestBody AlertService.Save input) {
        return service.create(input);
    }

    @PutMapping("/rules/{id}")
    @Audited("更新告警规则")
    public void update(@PathVariable long id, @Valid @RequestBody AlertService.Save input,
                       @RequestParam(defaultValue = "0") int revision) {
        service.update(id, revision, input);
    }

    @DeleteMapping("/rules/{id}")
    @Audited("删除告警规则")
    public void delete(@PathVariable long id, @RequestParam(defaultValue = "0") int revision) {
        service.delete(id, revision);
    }

    @GetMapping("/events/page")
    public AlertService.EventPage events(@RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "10") int size,
                                         @RequestParam(required = false) String status) {
        return service.events(page, size, status);
    }
}
