package com.noval.workbench.interfaces.rest.dto;

/**
 * 预设形象生成请求 DTO
 */
public class PresetImageRequest {
    private Long novelId;
    private String type;
    private String name;
    private String description;
    private String imageModelId;
    private String aspectRatio;
    private Long styleId;
    private String stylePrompt;

    public Long getNovelId() { return novelId; }
    public void setNovelId(Long novelId) { this.novelId = novelId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getImageModelId() { return imageModelId; }
    public void setImageModelId(String imageModelId) { this.imageModelId = imageModelId; }
    public String getAspectRatio() { return aspectRatio; }
    public void setAspectRatio(String aspectRatio) { this.aspectRatio = aspectRatio; }
    public Long getStyleId() { return styleId; }
    public void setStyleId(Long styleId) { this.styleId = styleId; }
    public String getStylePrompt() { return stylePrompt; }
    public void setStylePrompt(String stylePrompt) { this.stylePrompt = stylePrompt; }
}
