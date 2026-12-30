package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.PresetHighlight;
import com.noval.workbench.domain.model.PresetType;

/**
 * 预设高亮项 DTO：{ type: "CHARACTER", name: "张三" }
 */
public class PresetHighlightDto {
    private String type;
    private String name;

    public PresetHighlightDto() {
    }

    public PresetHighlightDto(String type, String name) {
        this.type = type;
        this.name = name;
    }

    public static PresetHighlightDto from(PresetHighlight highlight) {
        if (highlight == null) {
            return null;
        }
        return new PresetHighlightDto(
                highlight.getType() != null ? highlight.getType().name() : null,
                highlight.getName());
    }

    public PresetHighlight toDomain() {
        PresetType presetType = PresetType.fromString(type);
        if (presetType == null) {
            return null;
        }
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return new PresetHighlight(presetType, trimmed);
    }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
}
