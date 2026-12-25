package com.noval.gateway.infrastructure.opencode;

/**
 * Error raised while calling the local OpenCode v2 HTTP API.
 * The exception message is already formatted for returning to the gateway caller.
 */
public class OpenCodeException extends Exception {

    private final Integer httpStatus;
    private final String tag;
    private final String reason;
    private final Integer upstreamStatus;
    private final Long retryAfterMs;

    public OpenCodeException(String message) {
        super(message);
        this.httpStatus = null;
        this.tag = null;
        this.reason = null;
        this.upstreamStatus = null;
        this.retryAfterMs = null;
    }

    public OpenCodeException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = null;
        this.tag = null;
        this.reason = null;
        this.upstreamStatus = null;
        this.retryAfterMs = null;
    }

    public OpenCodeException(String message, Integer httpStatus, String tag, String reason,
                             Integer upstreamStatus, Long retryAfterMs, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.tag = tag;
        this.reason = reason;
        this.upstreamStatus = upstreamStatus;
        this.retryAfterMs = retryAfterMs;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public String getTag() {
        return tag;
    }

    public String getReason() {
        return reason;
    }

    public Integer getUpstreamStatus() {
        return upstreamStatus;
    }

    public Long getRetryAfterMs() {
        return retryAfterMs;
    }
}
