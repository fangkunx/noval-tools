package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.PresetItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 资产页展示项：来源于小说预设条目（角色/场景/道具）
 */
public class PresetAssetResponse {
    private final Long novelId;
    private final String novelTitle;
    private final String type;
    private final String name;
    private final String description;
    private final String imageUrl;
    private final List<String> imageUrls;

    public PresetAssetResponse(Long novelId, String novelTitle, PresetItem item) {
        this.novelId = novelId;
        this.novelTitle = novelTitle;
        this.type = item.getType() != null ? item.getType().name() : null;
        this.name = item.getName();
        this.description = item.getDescription();
        this.imageUrl = item.getImageUrl();
        this.imageUrls = item.getImageUrls() != null
                ? Collections.unmodifiableList(new ArrayList<>(item.getImageUrls()))
                : Collections.emptyList();
    }

    public Long getNovelId() { return novelId; }
    public String getNovelTitle() { return novelTitle; }
    public String getType() { return type; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getImageUrl() { return imageUrl; }
    public List<String> getImageUrls() { return imageUrls; }
}
