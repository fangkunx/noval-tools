package com.noval.gateway.infrastructure.provider;

import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DeepSeekProvider 模型清单支持 application.yml 配置的单测，不启动 Spring 上下文。
 */
class DeepSeekProviderConfigTest {

    @Test
    void getSupportedModels_fallsBackToDefaultsWhenNotConfigured() {
        DeepSeekProvider provider = provider(null);
        assertEquals(4, provider.getSupportedModels().size());
        assertTrue(provider.supportsModel("deepseek-chat"));
        assertTrue(provider.supportsModel("DEEPSEEK:deepseek-reasoner"));
        assertTrue(provider.getSupportedCapabilities().containsAll(
                Arrays.asList(Capability.CHAT, Capability.VISION)));
    }

    @Test
    void getSupportedModels_usesConfiguredModels() {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setModels(Arrays.asList(
                model("deepseek-v4.1-flash", null, "chat", "vision"),
                model("deepseek-v4-pro", "DeepSeek V4 Pro", "chat")));

        DeepSeekProvider provider = provider(settings);

        List<ModelSpec> models = provider.getSupportedModels();
        assertEquals(2, models.size());
        assertEquals("deepseek-v4.1-flash", models.get(0).getId());
        assertEquals("deepseek-v4.1-flash", models.get(0).getName());
        assertTrue(models.get(0).supportsCapability(Capability.VISION));
        assertEquals("deepseek-v4-pro", models.get(1).getId());
        assertEquals("DeepSeek V4 Pro", models.get(1).getName());
        assertFalse(models.get(1).supportsCapability(Capability.VISION));

        assertTrue(provider.supportsModel("deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("DEEPSEEK/deepseek-v4-pro"));
        assertFalse(provider.supportsModel("deepseek-chat"));
        assertEquals(2, provider.getSupportedCapabilities().size());
    }

    @Test
    void getSupportedModels_defaultsCapabilitiesToChat() {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setModels(java.util.Collections.singletonList(model("custom-model", null)));

        ModelSpec spec = provider(settings).getSupportedModels().get(0);
        assertEquals("custom-model", spec.getId());
        assertEquals(java.util.Collections.singleton(Capability.CHAT), spec.getCapabilities());
    }

    @Test
    void getSupportedModels_blankIdFailsFast() {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setModels(java.util.Collections.singletonList(model("  ", null, "CHAT")));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> provider(settings));
        assertTrue(error.getMessage().contains("id must not be blank"));
    }

    @Test
    void getSupportedModels_duplicateIdFailsFast() {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setModels(Arrays.asList(model("deepseek-chat", null), model("deepseek-chat", "dup")));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> provider(settings));
        assertTrue(error.getMessage().contains("Duplicate deepseek model id"));
    }

    @Test
    void getSupportedModels_unknownCapabilityFailsFast() {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setModels(java.util.Collections.singletonList(model("deepseek-chat", null, "AUDIO")));

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> provider(settings));
        assertTrue(error.getMessage().contains("Unknown capability 'AUDIO'"));
    }

    private static DeepSeekProvider provider(ProviderConfig.ProviderSettings settings) {
        return new DeepSeekProvider(settings, null);
    }

    private static ProviderConfig.ModelSettings model(String id, String name, String... capabilities) {
        ProviderConfig.ModelSettings model = new ProviderConfig.ModelSettings();
        model.setId(id);
        model.setName(name);
        model.setCapabilities(new ArrayList<>(Arrays.asList(capabilities)));
        return model;
    }
}
