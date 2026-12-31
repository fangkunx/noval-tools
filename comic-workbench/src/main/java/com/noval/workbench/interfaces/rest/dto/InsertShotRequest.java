package com.noval.workbench.interfaces.rest.dto;

/**
 * 插入分镜请求 DTO
 */
public class InsertShotRequest {
    /** 插入位置：BEFORE / AFTER */
    private String position;
    /** 新分镜的画面内容 */
    private String originalText;

    public String getPosition() { return position; }
    public void setPosition(String position) { this.position = position; }
    public String getOriginalText() { return originalText; }
    public void setOriginalText(String originalText) { this.originalText = originalText; }
}
