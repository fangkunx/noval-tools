package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Request body for POST /api/session: create a session bound to a specific model.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OpenCodeSessionCreateRequest {

    private final String title;
    private final OpenCodeModelRef model;

    public OpenCodeSessionCreateRequest(OpenCodeModelRef model) {
        this("gateway", model);
    }

    public OpenCodeSessionCreateRequest(String title, OpenCodeModelRef model) {
        this.title = title;
        this.model = model;
    }

    public String getTitle() {
        return title;
    }

    public OpenCodeModelRef getModel() {
        return model;
    }
}
