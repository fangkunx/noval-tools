package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.BatchSubmitResult;
import com.noval.workbench.application.ComicExportArchive;
import com.noval.workbench.application.ComicExportService;
import com.noval.workbench.application.ShotService;
import com.noval.workbench.domain.model.Shot;
import com.noval.workbench.domain.model.ShotState;
import com.noval.workbench.interfaces.rest.dto.BatchSubmitResponse;
import com.noval.workbench.interfaces.rest.dto.InsertShotRequest;
import com.noval.workbench.interfaces.rest.dto.ShotPresetHighlightRequest;
import com.noval.workbench.interfaces.rest.dto.ShotRequest;
import com.noval.workbench.interfaces.rest.dto.ShotResponse;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/shots")
public class ShotController {

    private static final Logger log = LoggerFactory.getLogger(ShotController.class);

    private final ShotService shotService;
    private final ComicExportService comicExportService;

    public ShotController(ShotService shotService, ComicExportService comicExportService) {
        this.shotService = shotService;
        this.comicExportService = comicExportService;
    }

    @GetMapping
    public ResponseEntity<?> listByNovel(
            @RequestParam Long novelId,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "0") int size) {
        if (size <= 0) {
            // size=0 表示查询全部（兼容旧逻辑）
            List<ShotResponse> all = shotService.listByNovelId(novelId).stream()
                    .map(ShotResponse::from)
                    .collect(Collectors.toList());
            PageResult result = new PageResult();
            result.data = all;
            result.total = all.size();
            result.page = 1;
            result.size = all.size();
            return ResponseEntity.ok((Object) result);
        }
        List<ShotResponse> paged = shotService.listByNovelIdPaged(novelId, page, size).stream()
                .map(ShotResponse::from)
                .collect(Collectors.toList());
        int total = shotService.countByNovelId(novelId);
        PageResult result = new PageResult();
        result.data = paged;
        result.total = total;
        result.page = page;
        result.size = size;
        return ResponseEntity.ok((Object) result);
    }

    /** 分页结果 */
    public static class PageResult {
        public List<ShotResponse> data;
        public int total;
        public int page;
        public int size;
    }

    /**
     * 批量导出漫画：把当前小说的全部分镜主图打包为 ZIP，图片按 001~00n 连续序号命名。
     * GET /api/shots/export?novelId=2
     */
    @GetMapping("/export")
    public ResponseEntity<?> exportComic(@RequestParam Long novelId) {
        ComicExportArchive archive = null;
        try {
            archive = comicExportService.exportComic(novelId);
            byte[] zipBytes = Files.readAllBytes(archive.getZipPath());
            Files.deleteIfExists(archive.getZipPath());
            String encodedName = encodeFileName(archive.getFileName());
            String disposition = "attachment; filename=\"comic-" + novelId + ".zip\"; filename*=UTF-8''" + encodedName;
            log.info("导出漫画完成: novelId={}, exported={}, skipped={}, zipSize={}",
                    novelId, archive.getExportedCount(), archive.getSkippedCount(), zipBytes.length);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType("application/zip"))
                    .contentLength(zipBytes.length)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("X-Exported-Count", String.valueOf(archive.getExportedCount()))
                    .header("X-Skipped-Count", String.valueOf(archive.getSkippedCount()))
                    .body((Object) zipBytes);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        } catch (Exception e) {
            if (archive != null) {
                try {
                    Files.deleteIfExists(archive.getZipPath());
                } catch (Exception ignored) {
                    // ignore cleanup failure
                }
            }
            log.error("导出漫画失败: novelId={}", novelId, e);
            String message = e.getMessage() != null ? e.getMessage() : "导出漫画失败";
            return ResponseEntity.status(500)
                    .body((Object) new ErrorResponse("Internal Server Error", message));
        }
    }

    private String encodeFileName(String fileName) {
        try {
            return URLEncoder.encode(fileName, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return "comic.zip";
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable Long id) {
        return shotService.getById(id)
                .map(s -> ResponseEntity.ok((Object) ShotResponse.from(s)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ShotResponse create(@RequestBody ShotRequest request) {
        Shot shot = shotService.create(request.toDomain());
        return ShotResponse.from(shot);
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody ShotRequest request) {
        Optional<Shot> opt = shotService.getById(id);
        if (!opt.isPresent()) {
            return ResponseEntity.status(404).body((Object) new ErrorResponse("Not Found", "分镜不存在"));
        }
        // 局部合并更新：请求中未提供的字段（null / sequence<=0）保留原值，
        // 避免前端只提交单个字段时把 sequence/novelId 等其余字段清空。
        Shot existing = opt.get();
        Shot merged = Shot.builder()
                .id(id)
                .novelId(request.getNovelId() != null ? request.getNovelId() : existing.getNovelId())
                .sequence(request.getSequence() > 0 ? request.getSequence() : existing.getSequence())
                .originalText(request.getOriginalText() != null ? request.getOriginalText() : existing.getOriginalText())
                .sceneDescription(request.getSceneDescription() != null ? request.getSceneDescription() : existing.getSceneDescription())
                .promptText(request.getPromptText() != null ? request.getPromptText() : existing.getPromptText())
                .mainImageUrl(request.getMainImageUrl() != null ? request.getMainImageUrl() : existing.getMainImageUrl())
                .altImageUrls(request.getAltImageUrls() != null ? request.getAltImageUrls() : existing.getAltImageUrls())
                .tags(request.getTags() != null ? request.getTags() : existing.getTags())
                .presetHighlights(existing.getPresetHighlights())
                .presetHighlightsManual(existing.isPresetHighlightsManual())
                .state(request.getState() != null ? ShotState.valueOf(request.getState()) : existing.getState())
                .errorMessage(existing.getErrorMessage())
                .build();
        Shot updated = shotService.update(id, merged);
        return ResponseEntity.ok((Object) ShotResponse.from(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        shotService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 在指定分镜上方或下方插入一条新分镜。
     * POST /api/shots/{id}/insert
     */
    @PostMapping("/{id}/insert")
    public ResponseEntity<?> insert(@PathVariable Long id, @RequestBody InsertShotRequest request) {
        try {
            Shot inserted = shotService.insert(id, request.getPosition(), request.getOriginalText());
            return ResponseEntity.ok((Object) ShotResponse.from(inserted));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PostMapping("/batch-infer")
    public ResponseEntity<?> batchInfer(
            @RequestParam Long novelId,
            @RequestParam(required = false, defaultValue = "all") String scope,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "10") int size,
            @RequestParam(required = false) Long templateId) {
        try {
            int submitted = shotService.batchInfer(novelId, scope, page, size, templateId);
            return ResponseEntity.ok((Object) new BatchSubmitResponse(submitted));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PostMapping("/batch-generate")
    public ResponseEntity<?> batchGenerate(
            @RequestParam Long novelId,
            @RequestParam(required = false, defaultValue = "all") String scope,
            @RequestParam(required = false, defaultValue = "1") int page,
            @RequestParam(required = false, defaultValue = "10") int size) {
        try {
            BatchSubmitResult result = shotService.batchGenerate(novelId, scope, page, size);
            return ResponseEntity.ok((Object) new BatchSubmitResponse(
                    result.getSubmittedCount(), result.getWarnings()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PostMapping("/{id}/infer")
    public ResponseEntity<?> inferSingle(@PathVariable Long id,
                                         @RequestParam(required = false) Long templateId) {
        try {
            int submitted = shotService.inferSingle(id, templateId);
            return ResponseEntity.ok((Object) new BatchSubmitResponse(submitted));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PostMapping("/{id}/generate")
    public ResponseEntity<?> generateSingle(@PathVariable Long id) {
        try {
            BatchSubmitResult result = shotService.generateSingle(id);
            return ResponseEntity.ok((Object) new BatchSubmitResponse(
                    result.getSubmittedCount(), result.getWarnings()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    /**
     * 手动设置分镜的预设高亮（点击预设名称徽章），标记为手动编辑。
     * PUT /api/shots/{id}/preset-highlights
     */
    @PutMapping("/{id}/preset-highlights")
    public ResponseEntity<?> updatePresetHighlights(
            @PathVariable Long id,
            @RequestBody ShotPresetHighlightRequest request) {
        try {
            Shot updated = shotService.setPresetHighlights(id, request.toDomainHighlights());
            return ResponseEntity.ok((Object) ShotResponse.from(updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    /**
     * 选择主图（从备选图中选择）
     * POST /api/shots/{id}/select-main-image?imageUrl=xxx
     */
    @PostMapping("/{id}/select-main-image")
    public ResponseEntity<?> selectMainImage(@PathVariable Long id, @RequestParam String imageUrl) {
        try {
            Shot updated = shotService.selectMainImage(id, imageUrl);
            return ResponseEntity.ok((Object) ShotResponse.from(updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }
}
