package com.noval.workbench.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 批量提交结果：成功提交数量 + 给前端的提示信息。
 */
public class BatchSubmitResult {
    private final int submittedCount;
    private final List<String> warnings;

    public BatchSubmitResult(int submittedCount, List<String> warnings) {
        this.submittedCount = submittedCount;
        this.warnings = warnings == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    public int getSubmittedCount() {
        return submittedCount;
    }

    public List<String> getWarnings() {
        return warnings;
    }
}
