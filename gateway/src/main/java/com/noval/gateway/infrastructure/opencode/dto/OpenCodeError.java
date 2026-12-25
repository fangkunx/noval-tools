package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * OpenCode v2 error payload. Examples:
 * {"_tag":"UnauthorizedError","message":"Authentication required"}
 * {"_tag":"ProviderRequestError","reason":"rate_limit","message":"...","status":429,"retryAfterMs":4214000}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeError {

    @JsonProperty("_tag")
    private String tag;
    private String message;
    private String reason;
    private Integer status;
    private Long retryAfterMs;
    private String providerID;
    private String modelID;

    public String getTag() {
        return tag;
    }

    public void setTag(String tag) {
        this.tag = tag;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public Long getRetryAfterMs() {
        return retryAfterMs;
    }

    public void setRetryAfterMs(Long retryAfterMs) {
        this.retryAfterMs = retryAfterMs;
    }

    public String getProviderID() {
        return providerID;
    }

    public void setProviderID(String providerID) {
        this.providerID = providerID;
    }

    public String getModelID() {
        return modelID;
    }

    public void setModelID(String modelID) {
        this.modelID = modelID;
    }
}
