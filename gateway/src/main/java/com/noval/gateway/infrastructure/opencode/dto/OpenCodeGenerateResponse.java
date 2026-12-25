package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Response body for POST /api/experimental/generate/text: { data: { text } }.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeGenerateResponse {

    private Data data;

    public Data getData() {
        return data;
    }

    public void setData(Data data) {
        this.data = data;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Data {
        private String text;

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }
}
