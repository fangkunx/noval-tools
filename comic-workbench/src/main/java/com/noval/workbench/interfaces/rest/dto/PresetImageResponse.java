package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.PresetItem;

import java.util.ArrayList;
import java.util.List;

/**
 * 预设形象生成响应 DTO
 */
public class PresetImageResponse {
    private String type;
    private String name;
    private String description;
    private String imageUrl;
    private List<String> imageUrls;

    public static PresetImageResponse from(PresetItem item) {
        PresetImageResponse resp = new PresetImageResponse();
        resp.type = item.getType() != null ? item.getType().name() : null;
        resp.name = item.getName();
        resp.description = item.getDescription();
        resp.imageUrl = item.getImageUrl();
        resp.imageUrls = new ArrayList<>(item.getImageUrls());
        return resp;
    }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public List<String> getImageUrls() { return imageUrls; }
    public void setImageUrls(List<String> imageUrls) { this.imageUrls = imageUrls; }
}
