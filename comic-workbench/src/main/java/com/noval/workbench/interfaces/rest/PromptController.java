package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.PromptService;
import com.noval.workbench.domain.model.Prompt;
import com.noval.workbench.domain.model.PromptCategory;
import com.noval.workbench.interfaces.rest.dto.PromptCategoryResponse;
import com.noval.workbench.interfaces.rest.dto.PromptRequest;
import com.noval.workbench.interfaces.rest.dto.PromptResponse;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/prompts")
public class PromptController {

    private final PromptService promptService;

    public PromptController(PromptService promptService) {
        this.promptService = promptService;
    }

    @GetMapping
    public List<PromptResponse> list(@RequestParam(required = false) String category) {
        return promptService.listByCategory(category).stream()
                .map(PromptResponse::from)
                .collect(Collectors.toList());
    }

    /**
     * 获取所有提示词分类列表（按 sortOrder 排序）
     */
    @GetMapping("/categories")
    public List<PromptCategoryResponse> listCategories() {
        return promptService.listCategories().stream()
                .map(PromptCategoryResponse::from)
                .collect(Collectors.toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable Long id) {
        return promptService.getById(id)
                .map(p -> ResponseEntity.ok(PromptResponse.from(p)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody PromptRequest request) {
        try {
            Prompt prompt = promptService.create(request.toDomain());
            return ResponseEntity.ok((Object) PromptResponse.from(prompt));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody PromptRequest request) {
        if (!promptService.getById(id).isPresent()) {
            return ResponseEntity.status(404).body((Object) new ErrorResponse("Not Found", "提示词不存在"));
        }
        try {
            Prompt updated = promptService.update(id, request.toDomain());
            return ResponseEntity.ok((Object) PromptResponse.from(updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        promptService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
