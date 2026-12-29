package com.noval.workbench.domain.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 可供漫画设置选择的 gateway 模型项。
 */
public class GatewayModelOption {
    private final String id;
    private final String name;
    private final String platform;
    private final String modelId;
    private final List<String> capabilities;

    public GatewayModelOption(String id, String name, String platform, String modelId,
                              List<String> capabilities) {
        this.id = id;
        this.name = name;
        this.platform = platform;
        this.modelId = modelId;
        this.capabilities = capabilities == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(capabilities));
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getPlatform() { return platform; }
    public String getModelId() { return modelId; }
    public List<String> getCapabilities() { return capabilities; }
}
