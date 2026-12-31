package com.noval.workbench.application;

import com.noval.workbench.domain.model.Novel;
import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetItem;
import com.noval.workbench.domain.model.PresetType;
import com.noval.workbench.domain.repository.NovelRepository;
import com.noval.workbench.domain.repository.PresetRepository;
import com.noval.workbench.infrastructure.storage.CloudImageStorage;
import com.noval.workbench.interfaces.rest.dto.PresetAssetKeyRequest;
import com.noval.workbench.interfaces.rest.dto.PresetAssetRequest;
import com.noval.workbench.interfaces.rest.dto.PresetAssetResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * 资产页应用服务：以小说预设为唯一数据源，聚合/增删改各小说的角色、场景、道具条目。
 */
@Service
public class PresetAssetService {

    private final PresetRepository presetRepository;
    private final NovelRepository novelRepository;
    private final CloudImageStorage cloudImageStorage;

    public PresetAssetService(PresetRepository presetRepository,
                              NovelRepository novelRepository,
                              CloudImageStorage cloudImageStorage) {
        this.presetRepository = presetRepository;
        this.novelRepository = novelRepository;
        this.cloudImageStorage = cloudImageStorage;
    }

    public List<PresetAssetResponse> list(Long novelId, String typeStr, String keyword) {
        PresetType filterType = null;
        if (typeStr != null && !typeStr.trim().isEmpty() && !"all".equalsIgnoreCase(typeStr.trim())) {
            filterType = PresetType.fromString(typeStr);
        }
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();

        Map<Long, String> novelTitles = new HashMap<>();
        for (Novel novel : novelRepository.findAll()) {
            novelTitles.put(novel.getId(), novel.getTitle());
        }

        List<Preset> presets;
        if (novelId != null) {
            presets = new ArrayList<>();
            Preset preset = presetRepository.findByNovelId(novelId).orElse(null);
            if (preset != null) {
                presets.add(preset);
            }
        } else {
            presets = presetRepository.findAll();
        }

        List<PresetAssetResponse> result = new ArrayList<>();
        for (Preset preset : presets) {
            Long nid = preset.getNovelId();
            String title = novelTitles.containsKey(nid) ? novelTitles.get(nid) : ("小说 #" + nid);
            appendAssets(result, nid, title, preset.getCharacters(), PresetType.CHARACTER, filterType, kw);
            appendAssets(result, nid, title, preset.getScenes(), PresetType.SCENE, filterType, kw);
            appendAssets(result, nid, title, preset.getProps(), PresetType.PROP, filterType, kw);
        }
        return result;
    }

    private void appendAssets(List<PresetAssetResponse> result, Long novelId, String novelTitle,
                              List<PresetItem> items, PresetType listType, PresetType filterType, String kw) {
        if (items == null) return;
        for (PresetItem item : items) {
            if (item == null) continue;
            PresetType actualType = item.getType() != null ? item.getType() : listType;
            if (filterType != null && actualType != filterType) continue;
            if (!kw.isEmpty()) {
                String name = item.getName() == null ? "" : item.getName().toLowerCase();
                String desc = item.getDescription() == null ? "" : item.getDescription().toLowerCase();
                if (!name.contains(kw) && !desc.contains(kw)) continue;
            }
            PresetItem normalized = normalizeItem(item, listType);
            result.add(new PresetAssetResponse(novelId, novelTitle, normalized));
        }
    }

    public PresetAssetResponse create(PresetAssetRequest request) {
        if (request == null) throw new IllegalArgumentException("请求参数不能为空");
        Long novelId = requireNovelId(request.getNovelId());
        PresetType type = requireType(request.getType());
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty()) throw new IllegalArgumentException("请输入资产名称");
        String description = request.getDescription() == null ? "" : request.getDescription().trim();

        Preset preset = presetRepository.findByNovelId(novelId).orElseGet(() -> emptyPreset(novelId));
        List<PresetItem> target = new ArrayList<>(listOf(preset, type));
        for (PresetItem item : target) {
            if (item != null && Objects.equals(item.getName(), name)) {
                throw new IllegalArgumentException("该小说下已存在同名资产: " + name);
            }
        }
        String imageUrl = request.getImageUrl() == null ? "" : request.getImageUrl().trim();
        List<String> imageUrls = mergeImageUrls(imageUrl, request.getImageUrls(), null);
        PresetItem newItem = new PresetItem(name, description, type, imageUrl, imageUrls);
        target.add(newItem);
        saveWithLists(preset, type, target);
        return new PresetAssetResponse(novelId, novel.getTitle(), newItem);
    }

    public PresetAssetResponse update(PresetAssetRequest request) {
        if (request == null) throw new IllegalArgumentException("请求参数不能为空");
        Long novelId = requireNovelId(request.getNovelId());
        PresetType type = requireType(request.getType());
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        Preset preset = presetRepository.findByNovelId(novelId)
                .orElseThrow(() -> new NoSuchElementException("预设不存在: " + novelId));
        String originalName = isBlank(request.getOriginalName()) ? request.getName() : request.getOriginalName();
        originalName = originalName == null ? "" : originalName.trim();
        String newName = request.getName() == null ? "" : request.getName().trim();
        if (newName.isEmpty()) throw new IllegalArgumentException("请输入资产名称");
        String description = request.getDescription() == null ? "" : request.getDescription().trim();

        List<PresetItem> target = new ArrayList<>(listOf(preset, type));
        int targetIndex = -1;
        for (int i = 0; i < target.size(); i++) {
            PresetItem item = target.get(i);
            if (item != null && Objects.equals(item.getName(), originalName)) {
                targetIndex = i;
                break;
            }
        }
        if (targetIndex < 0) throw new NoSuchElementException("资产不存在: " + originalName);
        if (!Objects.equals(originalName, newName)) {
            for (PresetItem item : target) {
                if (item != null && Objects.equals(item.getName(), newName)) {
                    throw new IllegalArgumentException("该小说下已存在同名资产: " + newName);
                }
            }
        }
        PresetItem old = target.get(targetIndex);
        String imageUrl = request.getImageUrl() != null
                ? request.getImageUrl().trim()
                : (old.getImageUrl() == null ? "" : old.getImageUrl());
        List<String> providedUrls = request.getImageUrls() != null
                ? request.getImageUrls() : old.getImageUrls();
        List<String> imageUrls = mergeImageUrls(imageUrl, providedUrls, old);
        PresetItem updated = new PresetItem(newName, description, type, imageUrl, imageUrls);
        target.set(targetIndex, updated);
        saveWithLists(preset, type, target);
        return new PresetAssetResponse(novelId, novel.getTitle(), updated);
    }

    public void delete(Long novelId, String typeStr, String name) {
        Long nid = requireNovelId(novelId);
        PresetType type = requireType(typeStr);
        String targetName = name == null ? "" : name.trim();
        if (targetName.isEmpty()) throw new IllegalArgumentException("缺少资产名称");
        Preset preset = presetRepository.findByNovelId(nid)
                .orElseThrow(() -> new NoSuchElementException("预设不存在: " + nid));
        List<PresetItem> target = new ArrayList<>(listOf(preset, type));
        boolean removed = target.removeIf(item -> item != null && Objects.equals(item.getName(), targetName));
        if (!removed) throw new NoSuchElementException("资产不存在: " + targetName);
        saveWithLists(preset, type, target);
    }

    /**
     * 一键链接（资产页单条）：上传该资产当前主图到云盘并替换 imageUrl/imageUrls 中同一张图。
     */
    public PresetAssetResponse uploadCloud(PresetAssetKeyRequest request) {
        if (request == null) throw new IllegalArgumentException("请求参数不能为空");
        Long novelId = requireNovelId(request.getNovelId());
        PresetType type = requireType(request.getType());
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty()) throw new IllegalArgumentException("缺少资产名称");
        Novel novel = novelRepository.findById(novelId)
                .orElseThrow(() -> new NoSuchElementException("小说不存在: " + novelId));
        Preset preset = presetRepository.findByNovelId(novelId)
                .orElseThrow(() -> new NoSuchElementException("预设不存在: " + novelId));
        List<PresetItem> target = new ArrayList<>(listOf(preset, type));
        int targetIndex = -1;
        for (int i = 0; i < target.size(); i++) {
            PresetItem item = target.get(i);
            if (item != null && Objects.equals(item.getName(), name)) {
                targetIndex = i;
                break;
            }
        }
        if (targetIndex < 0) throw new NoSuchElementException("资产不存在: " + name);
        PresetItem old = target.get(targetIndex);
        String oldMain = old.getImageUrl() == null ? "" : old.getImageUrl().trim();
        if (oldMain.isEmpty()) {
            return new PresetAssetResponse(novelId, novel.getTitle(), normalizeItem(old, type));
        }
        String cloudUrl = cloudImageStorage.upload(oldMain);
        List<String> newUrls = new ArrayList<>();
        for (String url : old.getImageUrls()) {
            String mapped = Objects.equals(url, oldMain) ? cloudUrl : url;
            if (mapped != null && !mapped.trim().isEmpty() && !newUrls.contains(mapped.trim())) {
                newUrls.add(mapped.trim());
            }
        }
        if (!newUrls.contains(cloudUrl)) {
            newUrls.add(cloudUrl);
        }
        PresetItem updated = new PresetItem(old.getName(), old.getDescription(), type, cloudUrl, newUrls);
        target.set(targetIndex, updated);
        saveWithLists(preset, type, target);
        return new PresetAssetResponse(novelId, novel.getTitle(), updated);
    }

    private Preset emptyPreset(Long novelId) {
        return new Preset.Builder()
                .novelId(novelId)
                .plotPromptTemplate(PresetService.DEFAULT_PLOT_PROMPT_TEMPLATE)
                .characterPromptTemplate(PresetService.DEFAULT_CHARACTER_PROMPT_TEMPLATE)
                .scenePromptTemplate(PresetService.DEFAULT_SCENE_PROMPT_TEMPLATE)
                .propPromptTemplate(PresetService.DEFAULT_PROP_PROMPT_TEMPLATE)
                .characters(new ArrayList<>())
                .scenes(new ArrayList<>())
                .props(new ArrayList<>())
                .build();
    }

    private List<PresetItem> listOf(Preset preset, PresetType type) {
        if (type == PresetType.CHARACTER) return preset.getCharacters();
        if (type == PresetType.SCENE) return preset.getScenes();
        return preset.getProps();
    }

    private void saveWithLists(Preset preset, PresetType changedType, List<PresetItem> changedList) {
        List<PresetItem> characters = changedType == PresetType.CHARACTER ? changedList : preset.getCharacters();
        List<PresetItem> scenes = changedType == PresetType.SCENE ? changedList : preset.getScenes();
        List<PresetItem> props = changedType == PresetType.PROP ? changedList : preset.getProps();
        Preset updated = new Preset.Builder()
                .id(preset.getId())
                .novelId(preset.getNovelId())
                .plotSummary(preset.getPlotSummary())
                .plotPromptTemplate(preset.getPlotPromptTemplate())
                .characterPromptTemplate(preset.getCharacterPromptTemplate())
                .scenePromptTemplate(preset.getScenePromptTemplate())
                .propPromptTemplate(preset.getPropPromptTemplate())
                .characters(characters)
                .scenes(scenes)
                .props(props)
                .build();
        presetRepository.save(updated);
    }

    private PresetItem normalizeItem(PresetItem item, PresetType fallbackType) {
        PresetType type = item.getType() != null ? item.getType() : fallbackType;
        return new PresetItem(item.getName(), item.getDescription(), type, item.getImageUrl(), item.getImageUrls());
    }

    private List<String> mergeImageUrls(String imageUrl, List<String> provided, PresetItem old) {
        List<String> source = provided != null
                ? provided
                : (old != null ? old.getImageUrls() : new ArrayList<String>());
        List<String> merged = new ArrayList<>();
        if (source != null) {
            for (String url : source) {
                if (url != null && !url.trim().isEmpty() && !merged.contains(url.trim())) {
                    merged.add(url.trim());
                }
            }
        }
        String main = imageUrl == null ? "" : imageUrl.trim();
        if (main.isEmpty() && old != null && old.getImageUrl() != null) {
            main = old.getImageUrl().trim();
        }
        if (!main.isEmpty() && !merged.contains(main)) {
            merged.add(main);
        }
        return merged;
    }

    private Long requireNovelId(Long novelId) {
        if (novelId == null) throw new IllegalArgumentException("缺少小说 ID");
        return novelId;
    }

    private PresetType requireType(String typeStr) {
        PresetType type = PresetType.fromString(typeStr);
        if (type == null) throw new IllegalArgumentException("非法类型: " + typeStr);
        return type;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
