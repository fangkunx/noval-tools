package com.noval.workbench.domain.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 预设条目：角色/场景/道具
 */
public class PresetItem {
    private final String name;
    private final String description;
    private final PresetType type;
    private final String imageUrl;
    private final List<String> imageUrls;

    public PresetItem(String name, String description, PresetType type, String imageUrl) {
        this(name, description, type, imageUrl, null);
    }

    public PresetItem(String name, String description, PresetType type,
                      String imageUrl, List<String> imageUrls) {
        this.name = name;
        this.description = description;
        this.type = type;
        this.imageUrl = imageUrl;
        List<String> merged = new ArrayList<>();
        if (imageUrls != null) {
            for (String url : imageUrls) {
                if (url != null && !url.trim().isEmpty() && !merged.contains(url.trim())) {
                    merged.add(url.trim());
                }
            }
        }
        if (imageUrl != null && !imageUrl.trim().isEmpty() && !merged.contains(imageUrl.trim())) {
            merged.add(imageUrl.trim());
        }
        this.imageUrls = Collections.unmodifiableList(merged);
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public PresetType getType() { return type; }
    public String getImageUrl() { return imageUrl; }
    public List<String> getImageUrls() { return imageUrls; }

    public static PresetItem fromJson(Map<String, Object> map) {
        List<String> urls = new ArrayList<>();
        Object rawUrls = map.get("imageUrls");
        if (rawUrls instanceof List) {
            for (Object o : (List<?>) rawUrls) {
                if (o != null) {
                    urls.add(String.valueOf(o));
                }
            }
        }
        return new PresetItem(
                (String) map.get("name"),
                (String) map.get("description"),
                PresetType.fromString((String) map.get("type")),
                (String) map.get("imageUrl"),
                urls
        );
    }

    public Map<String, Object> toJson() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("description", description);
        map.put("type", type != null ? type.name() : null);
        map.put("imageUrl", imageUrl);
        map.put("imageUrls", new ArrayList<>(imageUrls));
        return map;
    }
}
