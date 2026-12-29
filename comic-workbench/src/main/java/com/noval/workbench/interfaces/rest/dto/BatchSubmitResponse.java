package com.noval.workbench.interfaces.rest.dto;

/**
 * 批量提交响应：本次成功提交（抢占）的分镜数量
 */
public class BatchSubmitResponse {
    private int submittedCount;

    public BatchSubmitResponse() {
    }

    public BatchSubmitResponse(int submittedCount) {
        this.submittedCount = submittedCount;
    }

    public int getSubmittedCount() { return submittedCount; }
    public void setSubmittedCount(int submittedCount) { this.submittedCount = submittedCount; }
}
