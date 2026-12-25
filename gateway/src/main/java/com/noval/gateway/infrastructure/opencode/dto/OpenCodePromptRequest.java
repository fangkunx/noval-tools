package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.HashMap;
import java.util.Map;

/**
 * Request body for POST /api/session/{sessionID}/prompt.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OpenCodePromptRequest {

    private final String text;
    private final Map<String, Object> metadata;

    public OpenCodePromptRequest(String text) {
        this(text, null, null);
    }

    public OpenCodePromptRequest(String text, OpenCodeModelRef model, String variant) {
        this.text = text;
        this.metadata = buildMetadata(model, variant);
    }

    public String getText() {
        return text;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    private static Map<String, Object> buildMetadata(OpenCodeModelRef model, String variant) {
        if (variant == null || variant.trim().isEmpty() || model == null) {
            return null;
        }
        Map<String, Object> modelMeta = new HashMap<String, Object>();
        if (model.getId() != null) {
            modelMeta.put("modelID", model.getId());
        }
        if (model.getProviderID() != null) {
            modelMeta.put("providerID", model.getProviderID());
        }
        modelMeta.put("variant", variant.trim());

        Map<String, Object> meta = new HashMap<String, Object>();
        meta.put("model", modelMeta);
        return meta;
    }
}
