package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.PromptCategory;

/**
 * 提示词分类响应 DTO
 */
public class PromptCategoryResponse {
    private String name;
    private String label;
    private String description;
    private int sortOrder;

    public static PromptCategoryResponse from(PromptCategory category) {
        PromptCategoryResponse resp = new PromptCategoryResponse();
        resp.name = category.getName();
        resp.label = category.getLabel();
        resp.description = category.getDescription();
        resp.sortOrder = category.getSortOrder();
        return resp;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
}
