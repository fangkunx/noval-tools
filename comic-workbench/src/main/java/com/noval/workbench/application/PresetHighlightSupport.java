package com.noval.workbench.application;

import com.noval.workbench.domain.model.Preset;
import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.PresetItem;
import com.noval.workbench.domain.model.PresetType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 分镜预设高亮与垫图相关的纯规则工具。
 */
public final class PresetHighlightSupport {

    private PresetHighlightSupport() {
    }

    /**
     * 按名称子串匹配推理词：推理词包含预设条目 name 即命中。
     * 匹配顺序固定为 角色 → 场景 → 道具，名称去首尾空格、英文不区分大小写。
     */
    public static List<PresetHighlight> matchPresetHighlights(Preset preset, String promptText) {
        List<PresetHighlight> result = new ArrayList<>();
        if (preset == null || promptText == null) {
            return result;
        }
        String haystack = promptText.toLowerCase(Locale.ROOT);
        Set<String> seen = new HashSet<>();
        collectMatched(result, seen, preset.getCharacters(), PresetType.CHARACTER, haystack);
        collectMatched(result, seen, preset.getScenes(), PresetType.SCENE, haystack);
        collectMatched(result, seen, preset.getProps(), PresetType.PROP, haystack);
        return result;
    }

    private static void collectMatched(List<PresetHighlight> result, Set<String> seen,
                                       List<PresetItem> items, PresetType type, String haystack) {
        if (items == null) {
            return;
        }
        for (PresetItem item : items) {
            if (item == null) {
                continue;
            }
            String name = item.getName() == null ? "" : item.getName().trim();
            if (name.isEmpty()) {
                continue;
            }
            String needle = name.toLowerCase(Locale.ROOT);
            if (haystack.contains(needle)) {
                PresetHighlight highlight = new PresetHighlight(type, name);
                if (seen.add(highlight.key())) {
                    result.add(highlight);
                }
            }
        }
    }

    /**
     * 清洗高亮列表：过滤类型/名称为空、去重并保持顺序。
     */
    public static List<PresetHighlight> sanitize(List<PresetHighlight> highlights) {
        List<PresetHighlight> result = new ArrayList<>();
        if (highlights == null) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        for (PresetHighlight highlight : highlights) {
            if (highlight == null || highlight.getType() == null) {
                continue;
            }
            String name = highlight.getName() == null ? "" : highlight.getName().trim();
            if (name.isEmpty()) {
                continue;
            }
            PresetHighlight normalized = new PresetHighlight(highlight.getType(), name);
            if (seen.add(normalized.key())) {
                result.add(normalized);
            }
        }
        return result;
    }

    /**
     * 解析高亮项当前可用的公网图片地址：
     * 按 角色 → 场景 → 道具 的预设顺序收集，imageUrl 必须是 http(s)，按 URL 去重，不设数量上限。
     */
    public static List<String> resolvePublicImageUrls(Preset preset, List<PresetHighlight> highlights) {
        List<String> urls = new ArrayList<>();
        if (preset == null || highlights == null || highlights.isEmpty()) {
            return urls;
        }
        Set<String> keys = new HashSet<>();
        for (PresetHighlight highlight : highlights) {
            if (highlight == null || highlight.getType() == null) {
                continue;
            }
            String name = highlight.getName() == null ? "" : highlight.getName().trim();
            if (!name.isEmpty()) {
                keys.add(highlight.getType().name() + ":" + name);
            }
        }
        if (keys.isEmpty()) {
            return urls;
        }
        collectPublicUrls(urls, keys, preset.getCharacters(), PresetType.CHARACTER);
        collectPublicUrls(urls, keys, preset.getScenes(), PresetType.SCENE);
        collectPublicUrls(urls, keys, preset.getProps(), PresetType.PROP);
        return urls;
    }

    private static void collectPublicUrls(List<String> urls, Set<String> keys,
                                          List<PresetItem> items, PresetType type) {
        if (items == null) {
            return;
        }
        for (PresetItem item : items) {
            if (item == null) {
                continue;
            }
            String name = item.getName() == null ? "" : item.getName().trim();
            if (name.isEmpty() || !keys.contains(type.name() + ":" + name)) {
                continue;
            }
            String url = item.getImageUrl() == null ? "" : item.getImageUrl().trim();
            if (!isPublicImageUrl(url)) {
                continue;
            }
            if (!urls.contains(url)) {
                urls.add(url);
            }
        }
    }

    public static boolean isPublicImageUrl(String url) {
        if (url == null) {
            return false;
        }
        String value = url.trim().toLowerCase(Locale.ROOT);
        return value.startsWith("http://") || value.startsWith("https://");
    }
}
