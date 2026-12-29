package com.noval.gateway.application;

import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.spi.GatewayProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Provides access to available models across all providers.
 */
@Service
public class ModelService {

    private final RouterService routerService;

    public ModelService(RouterService routerService) {
        this.routerService = routerService;
    }

    /**
     * Get all available models across all providers.
     */
    public List<ModelSpec> getAllModels() {
        List<ModelSpec> all = new ArrayList<>();
        for (GatewayProvider provider : routerService.getAllProviders()) {
            all.addAll(provider.getSupportedModels());
        }
        return all;
    }

    /**
     * Get models filtered by capability.
     */
    public List<ModelSpec> getModelsByCapability(Capability capability) {
        List<ModelSpec> filtered = new ArrayList<>();
        for (GatewayProvider provider : routerService.getAllProviders()) {
            for (ModelSpec model : provider.getSupportedModels()) {
                if (model.supportsCapability(capability)) {
                    filtered.add(model);
                }
            }
        }
        return filtered;
    }

    /**
     * Check if a model exists and supports a capability.
     * findModel 内部负责 "平台/模型ID"、"平台:模型ID" 前缀解析，只比对该模型自身的 capabilities。
     */
    public boolean supportsCapability(String modelId, Capability capability) {
        for (GatewayProvider provider : routerService.getAllProviders()) {
            ModelSpec model = provider.findModel(modelId);
            if (model != null && model.supportsCapability(capability)) {
                return true;
            }
        }
        return false;
    }
}
