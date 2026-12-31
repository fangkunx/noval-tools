package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.PresetAssetService;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import com.noval.workbench.interfaces.rest.dto.PresetAssetKeyRequest;
import com.noval.workbench.interfaces.rest.dto.PresetAssetRequest;
import com.noval.workbench.interfaces.rest.dto.PresetAssetResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.NoSuchElementException;

/**
 * 资产页 API：以小说预设为唯一数据源聚合展示角色/场景/道具。
 */
@RestController
@RequestMapping("/api/preset-assets")
public class PresetAssetController {

    private final PresetAssetService presetAssetService;

    public PresetAssetController(PresetAssetService presetAssetService) {
        this.presetAssetService = presetAssetService;
    }

    @GetMapping
    public List<PresetAssetResponse> list(
            @RequestParam(required = false) Long novelId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword) {
        return presetAssetService.list(novelId, type, keyword);
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody PresetAssetRequest request) {
        try {
            return ResponseEntity.ok(presetAssetService.create(request));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PutMapping
    public ResponseEntity<?> update(@RequestBody PresetAssetRequest request) {
        try {
            return ResponseEntity.ok(presetAssetService.update(request));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @DeleteMapping
    public ResponseEntity<?> delete(@RequestParam Long novelId,
                                    @RequestParam String type,
                                    @RequestParam String name) {
        try {
            presetAssetService.delete(novelId, type, name);
            return ResponseEntity.noContent().build();
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    @PostMapping("/upload-cloud")
    public ResponseEntity<?> uploadCloud(@RequestBody PresetAssetKeyRequest request) {
        try {
            return ResponseEntity.ok(presetAssetService.uploadCloud(request));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404).body(new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(new ErrorResponse("Bad Request", e.getMessage()));
        }
    }
}
