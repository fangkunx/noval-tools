package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Request body for POST /api/experimental/generate/text.
 * The OpenCode v2.4.2 schema only accepts prompt and model.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeGenerateRequest {

    private String prompt;
    private OpenCodeModelRef model;

    public OpenCodeGenerateRequest() {
    }

    public OpenCodeGenerateRequest(String prompt, OpenCodeModelRef model) {
        this.prompt = prompt;
        this.model = model;
    }

    public String getPrompt() {
        return prompt;
    }

    public void setPrompt(String prompt) {
        this.prompt = prompt;
    }

    public OpenCodeModelRef getModel() {
        return model;
    }

    public void setModel(OpenCodeModelRef model) {
        this.model = model;
    }
}
