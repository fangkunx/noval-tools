package com.noval.workbench.application;

import com.noval.gateway.application.ModelService;
import com.noval.gateway.application.RouterService;
import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.workbench.domain.model.GatewayModelOption;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * gateway 模型目录与模型能力校验。
 */
@Service
public class GatewayModelCatalogService {

    private final RouterService routerService;
    private final ModelService gatewayModelService;

    public GatewayModelCatalogService(RouterService routerService, ModelService gatewayModelService) {
        this.routerService = routerService;
        this.gatewayModelService = gatewayModelService;
    }

    /**
     * 列出可用模型，capability 为空时返回全部。
     */
    public List<GatewayModelOption> listModels(String capabilityName) {
        Capability capability = (capabilityName == null || capabilityName.trim().isEmpty())
                ? null
                : Capability.from(capabilityName.trim());

        List<GatewayModelOption> result = new ArrayList<>();
        for (GatewayProvider provider : routerService.getAllProviders()) {
            String platform = resolvePlatform(provider);
            for (ModelSpec spec : provider.getSupportedModels()) {
                if (capability != null && !spec.supportsCapability(capability)) {
                    continue;
                }
                String prefixedId = platform + "/" + spec.getId();
                List<String> capabilities = spec.getCapabilities().stream()
                        .map(Enum::name)
                        .collect(Collectors.toList());
                result.add(new GatewayModelOption(
                        prefixedId,
                        spec.getName(),
                        platform,
                        spec.getId(),
                        capabilities
                ));
            }
        }
        return result;
    }

    /**
     * 校验文本推理模型：非空，且具备 CHAT 或 VISION 能力。
     */
    public void requireChatModel(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) {
            throw new IllegalArgumentException("请先在漫画设置中选择文本模型");
        }
        String trimmed = modelId.trim();
        boolean supported = gatewayModelService.supportsCapability(trimmed, Capability.CHAT)
                || gatewayModelService.supportsCapability(trimmed, Capability.VISION);
        if (!supported) {
            throw new IllegalArgumentException("所选文本模型不可用或能力不匹配: " + trimmed);
        }
    }

    /**
     * 校验图片生成模型：非空，且具备 IMAGE_GEN 能力。
     */
    public void requireImageModel(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) {
            throw new IllegalArgumentException("请先在漫画设置中选择图片模型");
        }
        String trimmed = modelId.trim();
        if (!gatewayModelService.supportsCapability(trimmed, Capability.IMAGE_GEN)) {
            throw new IllegalArgumentException("所选图片模型不可用或能力不匹配: " + trimmed);
        }
    }

    /**
     * 判断模型是否支持指定能力（如 IMAGE_EDIT / IMAGE_COMPOSE 垫图）。
     * 只按模型自身声明的能力判断，避免 Provider 级能力误套到同 Provider 其他模型。
     */
    public boolean supportsCapability(String modelId, Capability capability) {
        if (modelId == null || modelId.trim().isEmpty() || capability == null) {
            return false;
        }
        return gatewayModelService.supportsCapability(modelId.trim(), capability);
    }

    private String resolvePlatform(GatewayProvider provider) {
        Set<String> names = provider.getModelPlatformNames();
        if (names != null) {
            for (String name : names) {
                if (name != null && !name.trim().isEmpty()) {
                    return name.trim();
                }
            }
        }
        return provider.getProviderType().name();
    }
}
