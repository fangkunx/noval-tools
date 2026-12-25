package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Model metadata returned by GET /api/model.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeModelInfo {

    private String id;
    private String modelID;
    private String providerID;
    private String name;
    private String type;
    private Boolean enabled;
    private String status;
    private List<OpenCodeCost> cost;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getModelID() {
        return modelID;
    }

    public void setModelID(String modelID) {
        this.modelID = modelID;
    }

    public String getProviderID() {
        return providerID;
    }

    public void setProviderID(String providerID) {
        this.providerID = providerID;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public List<OpenCodeCost> getCost() {
        return cost;
    }

    public void setCost(List<OpenCodeCost> cost) {
        this.cost = cost;
    }
}
