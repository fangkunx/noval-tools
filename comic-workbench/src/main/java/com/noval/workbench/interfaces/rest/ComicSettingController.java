package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.ComicSettingService;
import com.noval.workbench.domain.model.ComicSetting;
import com.noval.workbench.interfaces.rest.dto.ComicSettingRequest;
import com.noval.workbench.interfaces.rest.dto.ComicSettingResponse;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

/**
 * 漫画设置控制器
 */
@RestController
@RequestMapping("/api/comic-settings")
public class ComicSettingController {

    private final ComicSettingService comicSettingService;

    public ComicSettingController(ComicSettingService comicSettingService) {
        this.comicSettingService = comicSettingService;
    }

    @GetMapping
    public ResponseEntity<ComicSettingResponse> getByNovel(@RequestParam Long novelId) {
        return comicSettingService.getByNovelId(novelId)
                .map(s -> ResponseEntity.ok(ComicSettingResponse.from(s)))
                .orElseGet(() -> ResponseEntity.ok(new ComicSettingResponse()));
    }

    @PostMapping
    public ResponseEntity<?> save(@RequestBody ComicSettingRequest request) {
        if (request.getNovelId() == null) {
            return ResponseEntity.badRequest().body(new ErrorResponse("Bad Request", "novelId 不能为空"));
        }
        Long novelId = request.getNovelId();
        Optional<ComicSetting> existing = comicSettingService.getByNovelId(novelId);
        ComicSetting setting = new ComicSetting.Builder()
                .id(existing.map(ComicSetting::getId).orElse(null))
                .novelId(novelId)
                .textModelId(request.getTextModelId())
                .imageModelId(request.getImageModelId())
                .artStyleId(request.getArtStyleId())
                .prefixPrompt(request.getPrefixPrompt())
                .suffixPrompt(request.getSuffixPrompt())
                .aspectRatio(request.getAspectRatio())
                .inferencePromptTemplateId(request.getInferencePromptTemplateId())
                .build();

        ComicSetting saved = comicSettingService.save(setting);
        return ResponseEntity.ok((Object) ComicSettingResponse.from(saved));
    }
}
