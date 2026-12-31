package com.noval.workbench.interfaces.rest.dto;

import java.util.List;

/**
 * 资产页新增/编辑预设条目的请求 DTO
 */
public class PresetAssetRequest {
    private Long novelId;
    private String type;
    private String originalName;
    private String name;
    private String description;
    private String imageUrl;
    private List<String> imageUrls;

    public Long getNovelId() { return novelId; }
    public void setNovelId(Long novelId) { this.novelId = novelId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public List<String> getImageUrls() { return imageUrls; }
    public void setImageUrls(List<String> imageUrls) { this.imageUrls = imageUrls; }
}
