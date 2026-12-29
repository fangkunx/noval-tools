package com.noval.workbench.interfaces.rest.dto;

/**
 * 预设形象主图切换请求 DTO
 */
public class PresetImageSelectRequest {
    private Long novelId;
    private String type;
    private String name;
    private String description;
    private String imageUrl;

    public Long getNovelId() { return novelId; }
    public void setNovelId(Long novelId) { this.novelId = novelId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
}
