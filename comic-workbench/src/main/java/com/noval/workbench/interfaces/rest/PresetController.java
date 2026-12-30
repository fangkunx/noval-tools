package com.noval.workbench.interfaces.rest;

import com.noval.workbench.application.PresetService;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetItem;
import com.noval.workbench.domain.model.PresetType;
import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.interfaces.rest.dto.ErrorResponse;
import com.noval.workbench.interfaces.rest.dto.PlotSummaryResponse;
import com.noval.workbench.interfaces.rest.dto.PresetImageRequest;
import com.noval.workbench.interfaces.rest.dto.PresetImageResponse;
import com.noval.workbench.interfaces.rest.dto.PresetImageSelectRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 预设控制器
 */
@RestController
@RequestMapping("/api/presets")
public class PresetController {

    private final PresetService presetService;
    private final NovelRepository novelRepository;

    public PresetController(PresetService presetService, NovelRepository novelRepository) {
        this.presetService = presetService;
        this.novelRepository = novelRepository;
    }

    @GetMapping
    public ResponseEntity<?> getByNovel(@RequestParam Long novelId) {
        return presetService.getByNovelId(novelId)
                .map(p -> ResponseEntity.ok((Object) toMap(p)))
                .orElseGet(() -> {
                    Map<String, Object> empty = new LinkedHashMap<>();
                    empty.put("plotPromptTemplate", PresetService.DEFAULT_PLOT_PROMPT_TEMPLATE);
                    empty.put("characterPromptTemplate", PresetService.DEFAULT_CHARACTER_PROMPT_TEMPLATE);
                    empty.put("scenePromptTemplate", PresetService.DEFAULT_SCENE_PROMPT_TEMPLATE);
                    empty.put("propPromptTemplate", PresetService.DEFAULT_PROP_PROMPT_TEMPLATE);
                    return ResponseEntity.ok((Object) empty);
                });
    }

    @PostMapping
    public ResponseEntity<?> save(@RequestBody Map<String, Object> body) {
        Long novelId = ((Number) body.get("novelId")).longValue();
        String plotSummary = (String) body.get("plotSummary");
        Optional<Preset> existing = presetService.getByNovelId(novelId);
        String plotPromptTemplate = (String) body.get("plotPromptTemplate");
        if (plotPromptTemplate == null) {
            plotPromptTemplate = existing.map(Preset::getPlotPromptTemplate)
                    .orElse(PresetService.DEFAULT_PLOT_PROMPT_TEMPLATE);
        }
        String characterPromptTemplate = (String) body.get("characterPromptTemplate");
        if (characterPromptTemplate == null) {
            characterPromptTemplate = existing.map(Preset::getCharacterPromptTemplate)
                    .orElse(PresetService.DEFAULT_CHARACTER_PROMPT_TEMPLATE);
        }
        String scenePromptTemplate = (String) body.get("scenePromptTemplate");
        if (scenePromptTemplate == null) {
            scenePromptTemplate = existing.map(Preset::getScenePromptTemplate)
                    .orElse(PresetService.DEFAULT_SCENE_PROMPT_TEMPLATE);
        }
        String propPromptTemplate = (String) body.get("propPromptTemplate");
        if (propPromptTemplate == null) {
            propPromptTemplate = existing.map(Preset::getPropPromptTemplate)
                    .orElse(PresetService.DEFAULT_PROP_PROMPT_TEMPLATE);
        }
        List<PresetItem> characters = parseItems((List<?>) body.get("characters"));
        List<PresetItem> scenes = parseItems((List<?>) body.get("scenes"));
        List<PresetItem> props = parseItems((List<?>) body.get("props"));

        Preset preset = new Preset.Builder()
                .id(existing.map(Preset::getId).orElse(null))
                .novelId(novelId)
                .plotSummary(plotSummary)
                .plotPromptTemplate(plotPromptTemplate)
                .characterPromptTemplate(characterPromptTemplate)
                .scenePromptTemplate(scenePromptTemplate)
                .propPromptTemplate(propPromptTemplate)
                .characters(characters)
                .scenes(scenes)
                .props(props)
                .build();

        Preset saved = presetService.save(preset);
        return ResponseEntity.ok((Object) toMap(saved));
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@RequestParam Long novelId) {
        presetService.deleteByNovelId(novelId);
        return ResponseEntity.noContent().build();
    }

    /**
     * 调用所选文本模型推理小说剧情梗概
     * POST /api/presets/infer-plot-summary?novelId=123
     */
    @PostMapping("/infer-plot-summary")
    public ResponseEntity<?> inferPlotSummary(@RequestParam Long novelId) {
        try {
            String plotSummary = presetService.inferPlotSummary(novelId);
            return ResponseEntity.ok((Object) new PlotSummaryResponse(plotSummary));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                    .body((Object) new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    /**
     * 智能生成预设（角色/场景/道具）
     * POST /api/presets/smart?novelId=123&type=character&templateId=456
     * 返回: { "items": [{"name":"...","description":"...","type":"...","imageUrl":""}] }
     */
    @PostMapping("/smart")
    public ResponseEntity<?> smartGenerate(@RequestParam Long novelId, 
                                           @RequestParam String type,
                                           @RequestParam(required = false) Long templateId) {
        PresetType presetType = PresetType.fromString(type);
        if (presetType == null) {
            return ResponseEntity.badRequest().body(Collections.singletonMap("error", "非法类型: " + type));
        }
        Optional<Novel> novelOpt = novelRepository.findById(novelId);
        if (!novelOpt.isPresent()) {
            return ResponseEntity.badRequest().body(Collections.singletonMap("error", "小说不存在"));
        }
        Novel novel = novelOpt.get();
        String content = novel.getContent();
        if (content == null || content.trim().isEmpty()) {
            return ResponseEntity.ok(Collections.singletonMap("items", Collections.emptyList()));
        }

        List<PresetItem> items;
        try {
            if (presetType == PresetType.CHARACTER) {
                items = presetService.inferCharacters(novelId, templateId);
            } else if (presetType == PresetType.SCENE) {
                items = presetService.inferScenes(novelId, templateId);
            } else {
                items = presetService.inferProps(novelId, templateId);
            }
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                    .body(Collections.singletonMap("error", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                    .body(Collections.singletonMap("error", e.getMessage()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items.stream().map(PresetItem::toJson).collect(Collectors.toList()));
        return ResponseEntity.ok(result);
    }


    /**
     * 为单个预设条目生成形象图
     * POST /api/presets/generate-image
     */
    @PostMapping("/generate-image")
    public ResponseEntity<?> generateImage(@RequestBody PresetImageRequest request) {
        try {
            PresetItem item = presetService.generatePresetImage(request);
            return ResponseEntity.ok((Object) PresetImageResponse.from(item));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                    .body((Object) new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    /**
     * 一键链接：将预设条目当前主图（imageUrl）上传到云盘（默认七牛云），
     * 并把 imageUrl 及 imageUrls 中同一张图替换为云盘地址
     * POST /api/presets/upload-to-cloud?novelId=123
     */
    @PostMapping("/upload-to-cloud")
    public ResponseEntity<?> uploadToCloud(@RequestParam Long novelId) {
        try {
            Preset preset = presetService.uploadPresetImagesToCloud(novelId);
            return ResponseEntity.ok((Object) toMap(preset));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                    .body((Object) new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    /**
     * 手动切换预设条目的主图
     * POST /api/presets/select-image
     */
    @PostMapping("/select-image")
    public ResponseEntity<?> selectImage(@RequestBody PresetImageSelectRequest request) {
        try {
            PresetItem item = presetService.selectPresetImage(request);
            return ResponseEntity.ok((Object) PresetImageResponse.from(item));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                    .body((Object) new ErrorResponse("Not Found", e.getMessage()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                    .body((Object) new ErrorResponse("Bad Request", e.getMessage()));
        }
    }

    private List<PresetItem> parseItems(List<?> raw) {
        if (raw == null) return new ArrayList<>();
        List<PresetItem> items = new ArrayList<>();
        for (Object o : raw) {
            if (o instanceof Map) {
                items.add(PresetItem.fromJson((Map<String, Object>) o));
            }
        }
        return items;
    }

    private Map<String, Object> toMap(Preset preset) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", preset.getId());
        map.put("novelId", preset.getNovelId());
        map.put("plotSummary", preset.getPlotSummary());
        String promptTemplate = preset.getPlotPromptTemplate();
        map.put("plotPromptTemplate", (promptTemplate == null || promptTemplate.trim().isEmpty())
                ? PresetService.DEFAULT_PLOT_PROMPT_TEMPLATE : promptTemplate);
        String characterPromptTemplate = preset.getCharacterPromptTemplate();
        map.put("characterPromptTemplate",
                (characterPromptTemplate == null || characterPromptTemplate.trim().isEmpty())
                        ? PresetService.DEFAULT_CHARACTER_PROMPT_TEMPLATE : characterPromptTemplate);
        String scenePromptTemplate = preset.getScenePromptTemplate();
        map.put("scenePromptTemplate",
                (scenePromptTemplate == null || scenePromptTemplate.trim().isEmpty())
                        ? PresetService.DEFAULT_SCENE_PROMPT_TEMPLATE : scenePromptTemplate);
        String propPromptTemplate = preset.getPropPromptTemplate();
        map.put("propPromptTemplate",
                (propPromptTemplate == null || propPromptTemplate.trim().isEmpty())
                        ? PresetService.DEFAULT_PROP_PROMPT_TEMPLATE : propPromptTemplate);
        map.put("characters", preset.getCharacters().stream().map(PresetItem::toJson).collect(Collectors.toList()));
        map.put("scenes", preset.getScenes().stream().map(PresetItem::toJson).collect(Collectors.toList()));
        map.put("props", preset.getProps().stream().map(PresetItem::toJson).collect(Collectors.toList()));
        return map;
    }
}
