package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Response body wrapper for GET /api/model.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeModelListResponse {

    private List<OpenCodeModelInfo> data;

    public List<OpenCodeModelInfo> getData() {
        return data;
    }

    public void setData(List<OpenCodeModelInfo> data) {
        this.data = data;
    }
}
