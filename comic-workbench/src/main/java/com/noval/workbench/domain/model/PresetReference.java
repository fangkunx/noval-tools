package com.noval.workbench.domain.model;

/**
 * 分镜垫图参考：高亮预设项及其当前主图公网地址。
 * 用于图生图时按顺序标注第几张参考图是什么。
 */
public class PresetReference {

    private final PresetType type;
    private final String name;
    private final String imageUrl;

    public PresetReference(PresetType type, String name, String imageUrl) {
        this.type = type;
        this.name = name;
        this.imageUrl = imageUrl;
    }

    public PresetType getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    public String getImageUrl() {
        return imageUrl;
    }
}
