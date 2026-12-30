package com.noval.workbench.interfaces.rest.dto;

/**
 * 漫画设置保存请求 DTO
 */
public class ComicSettingRequest {
    private Long novelId;
    private String textModelId;
    private String imageModelId;
    private String artStyleId;
    private String prefixPrompt;
    private String suffixPrompt;
    private String aspectRatio;
    private Long inferencePromptTemplateId;

    public Long getNovelId() { return novelId; }
    public void setNovelId(Long novelId) { this.novelId = novelId; }
    public String getTextModelId() { return textModelId; }
    public void setTextModelId(String textModelId) { this.textModelId = textModelId; }
    public String getImageModelId() { return imageModelId; }
    public void setImageModelId(String imageModelId) { this.imageModelId = imageModelId; }
    public String getArtStyleId() { return artStyleId; }
    public void setArtStyleId(String artStyleId) { this.artStyleId = artStyleId; }
    public String getPrefixPrompt() { return prefixPrompt; }
    public void setPrefixPrompt(String prefixPrompt) { this.prefixPrompt = prefixPrompt; }
    public String getSuffixPrompt() { return suffixPrompt; }
    public void setSuffixPrompt(String suffixPrompt) { this.suffixPrompt = suffixPrompt; }
    public String getAspectRatio() { return aspectRatio; }
    public void setAspectRatio(String aspectRatio) { this.aspectRatio = aspectRatio; }
    public Long getInferencePromptTemplateId() { return inferencePromptTemplateId; }
    public void setInferencePromptTemplateId(Long inferencePromptTemplateId) {
        this.inferencePromptTemplateId = inferencePromptTemplateId;
    }
}
