package com.noval.workbench.domain.model;

/**
 * 分镜插入位置枚举：在参考分镜之前 / 之后
 */
public enum InsertPosition {
    BEFORE("之前"),
    AFTER("之后");

    private final String label;

    InsertPosition(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 从字符串解析插入位置，兼容大小写（before / BEFORE），无法识别时返回 null
     */
    public static InsertPosition fromString(String value) {
        if (value == null) return null;
        for (InsertPosition p : values()) {
            if (p.name().equalsIgnoreCase(value.trim())) {
                return p;
            }
        }
        return null;
    }
}
