package com.noval.gateway.infrastructure.opencode.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

/**
 * OpenCode model cost entry. All fields zero means the model is free.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class OpenCodeCost {

    private BigDecimal input;
    private BigDecimal output;
    private Cache cache;

    public BigDecimal getInput() {
        return input;
    }

    public void setInput(BigDecimal input) {
        this.input = input;
    }

    public BigDecimal getOutput() {
        return output;
    }

    public void setOutput(BigDecimal output) {
        this.output = output;
    }

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Cache {
        private BigDecimal read;
        private BigDecimal write;

        public BigDecimal getRead() {
            return read;
        }

        public void setRead(BigDecimal read) {
            this.read = read;
        }

        public BigDecimal getWrite() {
            return write;
        }

        public void setWrite(BigDecimal write) {
            this.write = write;
        }
    }
}
