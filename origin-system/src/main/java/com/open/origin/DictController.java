package com.open.origin;

import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/system/dict")
public class DictController {
    private final DictService dict;
    private final AccessService access;

    public DictController(DictService dict, AccessService access) {
        this.dict = dict;
        this.access = access;
    }

    @GetMapping("/types")
    @Audited("查询数据字典类型")
    public List<DictService.TypeItem> listTypes() { return dict.listTypes(); }

    @PostMapping("/types")
    @Audited("新增数据字典类型")
    public void createType(@RequestBody DictService.TypeItem item) { dict.saveType(null, item); }

    @PutMapping("/types/{code}")
    @Audited("修改数据字典类型")
    public void updateType(@PathVariable String code, @RequestBody DictService.TypeItem item) { dict.saveType(code, item); }

    @DeleteMapping("/types/{code}")
    @Audited("删除数据字典类型")
    public void removeType(@PathVariable String code, @RequestParam int revision) { dict.removeType(code, revision); }

    @GetMapping("/items")
    @Audited("查询数据字典项")
    public List<DictService.DictItem> listItems(@RequestParam String typeCode) { return dict.listItems(typeCode); }

    @PostMapping("/items")
    @Audited("新增数据字典项")
    public void createItem(@RequestParam String typeCode, @RequestBody DictService.DictItem item) { dict.saveItem(typeCode, null, item); }

    @PutMapping("/items/{code}")
    @Audited("修改数据字典项")
    public void updateItem(@RequestParam String typeCode, @PathVariable String code, @RequestBody DictService.DictItem item) { dict.saveItem(typeCode, code, item); }

    @DeleteMapping("/items/{code}")
    @Audited("删除数据字典项")
    public void removeItem(@RequestParam String typeCode, @PathVariable String code) { dict.removeItem(typeCode, code); }
}
