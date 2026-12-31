package com.noval.workbench.interfaces.rest.dto;

/**
 * 图片上传响应 DTO
 */
public class ImageUploadResponse {
    private final String imageUrl;

    public ImageUploadResponse(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public String getImageUrl() {
        return imageUrl;
    }
}
