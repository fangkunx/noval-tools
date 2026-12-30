package com.noval.workbench.interfaces.rest.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量提交响应：本次成功提交（抢占）的分镜数量 + 提示信息
 */
public class BatchSubmitResponse {
    private int submittedCount;
    private List<String> warnings = new ArrayList<>();

    public BatchSubmitResponse() {
    }

    public BatchSubmitResponse(int submittedCount) {
        this.submittedCount = submittedCount;
    }

    public BatchSubmitResponse(int submittedCount, List<String> warnings) {
        this.submittedCount = submittedCount;
        this.warnings = warnings == null ? new ArrayList<String>() : new ArrayList<>(warnings);
    }

    public int getSubmittedCount() { return submittedCount; }
    public void setSubmittedCount(int submittedCount) { this.submittedCount = submittedCount; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }
}
