package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.ComicSetting;

/**
 * 漫画设置响应 DTO
 */
public class ComicSettingResponse {
    private Long id;
    private Long novelId;
    private String textModelId;
    private String imageModelId;
    private String artStyleId;
    private String prefixPrompt;
    private String suffixPrompt;
    private String aspectRatio;
    private Long inferencePromptTemplateId;

    public static ComicSettingResponse from(ComicSetting setting) {
        ComicSettingResponse resp = new ComicSettingResponse();
        resp.id = setting.getId();
        resp.novelId = setting.getNovelId();
        resp.textModelId = setting.getTextModelId();
        resp.imageModelId = setting.getImageModelId();
        resp.artStyleId = setting.getArtStyleId();
        resp.prefixPrompt = setting.getPrefixPrompt();
        resp.suffixPrompt = setting.getSuffixPrompt();
        resp.aspectRatio = setting.getAspectRatio();
        resp.inferencePromptTemplateId = setting.getInferencePromptTemplateId();
        return resp;
    }

    public Long getId() { return id; }
    public Long getNovelId() { return novelId; }
    public String getTextModelId() { return textModelId; }
    public String getImageModelId() { return imageModelId; }
    public String getArtStyleId() { return artStyleId; }
    public String getPrefixPrompt() { return prefixPrompt; }
    public String getSuffixPrompt() { return suffixPrompt; }
    public String getAspectRatio() { return aspectRatio; }
    public Long getInferencePromptTemplateId() { return inferencePromptTemplateId; }
}
