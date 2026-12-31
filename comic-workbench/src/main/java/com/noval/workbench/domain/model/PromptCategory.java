package com.noval.workbench.domain.model;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 提示词分类枚举
 */
public enum PromptCategory {

    INFERENCE_TEMPLATE("推理模板", "用于分镜推理的提示词模板", 1),
    SMART_CHARACTER("智能角色", "智能推理角色设定的模板", 2),
    SMART_SCENE("智能场景", "智能推理场景设定的模板", 3),
    SMART_PROP("智能道具", "智能推理道具设定的模板", 4),
    CHARACTER_SETTING("角色设定", "角色形象、性格、背景等设定", 5),
    SCENE_DESCRIPTION("场景描述", "场景环境、氛围、光影等描述", 6),
    PLOT_DEVELOPMENT("情节发展", "剧情推进、冲突、转折等", 7),
    DIALOGUE_GENERATION("对话生成", "角色对话、内心独白等", 8),
    ART_STYLE_DESCRIPTION("画风描述", "画面风格、技法、参考等", 9),
    PREFIX_SUFFIX("前后缀", "提示词的前缀和后缀", 10),
    PRESET_IMAGE_SUFFIX("预设生图后缀", "生成场景/道具预设图时自动追加的禁止内容", 11),
    PRESET_SCENE_SUFFIX("场景生图后缀", "生成场景预设图时自动追加的类型限定内容", 12),
    PRESET_PROP_SUFFIX("道具生图后缀", "生成道具预设图时自动追加的类型限定内容", 13),
    POPULAR_OPENING("爆款开头", "吸引读者的开头模板", 14),
    OTHER("其他", "未分类的提示词", 99);

    private final String label;
    private final String description;
    private final int sortOrder;

    PromptCategory(String label, String description, int sortOrder) {
        this.label = label;
        this.description = description;
        this.sortOrder = sortOrder;
    }

    public String getName() {
        return name();
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    /**
     * 根据枚举 name 查找枚举值，找不到返回 OTHER
     */
    public static PromptCategory fromName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return OTHER;
        }
        for (PromptCategory category : values()) {
            if (category.name().equals(name)) {
                return category;
            }
        }
        return OTHER;
    }

    /**
     * 根据中文标签查找枚举值，找不到返回 OTHER
     */
    public static PromptCategory fromLabel(String label) {
        if (label == null || label.trim().isEmpty()) {
            return OTHER;
        }
        for (PromptCategory category : values()) {
            if (category.label.equals(label)) {
                return category;
            }
        }
        return OTHER;
    }

    /**
     * 获取按 sortOrder 排序的所有分类列表
     */
    public static List<PromptCategory> sorted() {
        return Arrays.stream(values())
                .sorted(Comparator.comparingInt(PromptCategory::getSortOrder))
                .collect(Collectors.toList());
    }
}
