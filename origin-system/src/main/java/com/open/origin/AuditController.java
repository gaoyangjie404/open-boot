package com.open.origin;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/system/audit/{category}")
public class AuditController {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneId.of("Asia/Shanghai"));
    private final AuditService service;

    public AuditController(AuditService service) { this.service = service; }

    @GetMapping
    @Audited("查询审计日志")
    public AuditService.Page list(@PathVariable String category, @ModelAttribute AuditService.Filter filter) {
        return service.search(category, filter, false);
    }

    @GetMapping("/export")
    @Audited("导出审计日志")
    public ResponseEntity<byte[]> export(@PathVariable String category, @ModelAttribute AuditService.Filter filter) {
        var data = service.search(category, filter, true);
        var csv = new StringBuilder("\uFEFF时间(北京时间),账号,用户ID,事件,结果,HTTP状态,连接IP,浏览器,系统,请求方式,路径,耗时(ms),请求ID\r\n");
        for (var row : data.items()) {
            String[] fields = { TIME.format(Instant.ofEpochMilli(row.time())), row.username(), row.actorId(),
                    row.action(), row.status() < 400 ? "成功" : "失败", String.valueOf(row.status()), row.ip(),
                    row.browser(), row.os(), row.method(), row.route(), String.valueOf(row.duration()), row.requestId() };
            csv.append(Arrays.stream(fields).map(AuditController::cell).collect(Collectors.joining(","))).append("\r\n");
        }
        return ResponseEntity.ok().header("Content-Type", "text/csv;charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=" + category + ".csv")
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String cell(String value) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}]", " ").strip();
        if (!clean.isEmpty() && "=+-@＝＋－＠".indexOf(clean.charAt(0)) >= 0) clean = "'" + clean;
        return "\"" + clean.replace("\"", "\"\"") + "\"";
    }
}
