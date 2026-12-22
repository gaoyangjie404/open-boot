package com.open.origin;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/ai/knowledge")
public class AiKnowledgeController {
    private final AiService service;

    public AiKnowledgeController(AiService service) {
        this.service = service;
    }

    @GetMapping
    @Audited("查询 AI 知识库")
    public List<AiService.View> list() {
        return service.listKnowledge();
    }

    @PostMapping
    @Audited("新增 AI 知识库")
    public AiService.View create(@RequestBody Map<String, String> body) {
        return service.createKnowledge(body.get("title"), body.get("content"));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Audited("导入 AI 知识文件")
    public AiService.View upload(@RequestPart("file") MultipartFile file) throws java.io.IOException {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        if (!(name.toLowerCase().endsWith(".txt") || name.toLowerCase().endsWith(".md")))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "目前仅支持 TXT 和 Markdown 文件");
        if (file.isEmpty() || file.getSize() > 1_048_576)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "文件不能为空且不超过 1 MB");
        String title = name.replaceAll("(?i)\\.(txt|md)$", "");
        return service.createKnowledge(title, new String(file.getBytes(), StandardCharsets.UTF_8));
    }

    @PutMapping("/{id}")
    @Audited("更新 AI 知识库")
    public AiService.View update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return service.updateKnowledge(id,
                (String) body.get("title"),
                (String) body.get("content"),
                body.get("enabled") == null ? null : (Boolean) body.get("enabled"));
    }

    @DeleteMapping("/{id}")
    @Audited("删除 AI 知识库")
    public void delete(@PathVariable Long id) {
        service.deleteKnowledge(id);
    }

    @PostMapping("/{id}/reindex")
    @Audited("重新索引 AI 知识库")
    public void reindex(@PathVariable Long id) {
        service.reindexKnowledge(id);
    }
}
