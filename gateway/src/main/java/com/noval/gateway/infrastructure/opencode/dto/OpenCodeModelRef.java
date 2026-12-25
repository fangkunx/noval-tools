package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * OpenCode v2 model reference: { providerID, id }.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeModelRef {

    private String providerID;
    private String id;

    public OpenCodeModelRef() {
    }

    public OpenCodeModelRef(String providerID, String id) {
        this.providerID = providerID;
        this.id = id;
    }

    public String getProviderID() {
        return providerID;
    }

    public void setProviderID(String providerID) {
        this.providerID = providerID;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }
}
