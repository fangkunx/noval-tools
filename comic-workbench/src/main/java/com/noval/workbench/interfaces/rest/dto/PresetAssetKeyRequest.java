package com.noval.workbench.interfaces.rest.dto;

/**
 * 资产页单个预设条目的定位 key
 */
public class PresetAssetKeyRequest {
    private Long novelId;
    private String type;
    private String name;

    public Long getNovelId() { return novelId; }
    public void setNovelId(Long novelId) { this.novelId = novelId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
