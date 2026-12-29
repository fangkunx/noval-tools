package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.GatewayModelOption;

import java.util.List;

/**
 * gateway 模型目录响应 DTO
 */
public class GatewayModelResponse {
    private String id;
    private String name;
    private String platform;
    private String modelId;
    private List<String> capabilities;

    public static GatewayModelResponse from(GatewayModelOption option) {
        GatewayModelResponse resp = new GatewayModelResponse();
        resp.id = option.getId();
        resp.name = option.getName();
        resp.platform = option.getPlatform();
        resp.modelId = option.getModelId();
        resp.capabilities = option.getCapabilities();
        return resp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getPlatform() { return platform; }
    public void setPlatform(String platform) { this.platform = platform; }
    public String getModelId() { return modelId; }
    public void setModelId(String modelId) { this.modelId = modelId; }
    public List<String> getCapabilities() { return capabilities; }
    public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
}
