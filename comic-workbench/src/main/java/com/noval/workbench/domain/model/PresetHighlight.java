package com.noval.workbench.domain.model;

import java.util.Objects;

/**
 * 分镜选中的预设条目（角色/场景/道具高亮项），用于生图垫图。
 */
public class PresetHighlight {
    private final PresetType type;
    private final String name;

    public PresetHighlight(PresetType type, String name) {
        this.type = type;
        this.name = name == null ? "" : name.trim();
    }

    public PresetType getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    public String key() {
        return type != null ? type.name() + ":" + name : name;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PresetHighlight)) return false;
        PresetHighlight that = (PresetHighlight) o;
        return type == that.type && Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, name);
    }
}
