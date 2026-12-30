package com.noval.workbench.interfaces.rest.dto;

import com.noval.workbench.domain.model.PresetHighlight;

import java.util.ArrayList;
import java.util.List;

/**
 * 手动更新分镜预设高亮的请求 DTO。
 */
public class ShotPresetHighlightRequest {
    private List<PresetHighlightDto> highlights = new ArrayList<>();

    public List<PresetHighlight> toDomainHighlights() {
        List<PresetHighlight> result = new ArrayList<>();
        if (highlights == null) {
            return result;
        }
        for (PresetHighlightDto dto : highlights) {
            if (dto == null) {
                continue;
            }
            PresetHighlight highlight = dto.toDomain();
            if (highlight != null) {
                result.add(highlight);
            }
        }
        return result;
    }

    public List<PresetHighlightDto> getHighlights() { return highlights; }
    public void setHighlights(List<PresetHighlightDto> highlights) { this.highlights = highlights; }
}
