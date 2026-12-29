package com.noval.gateway.domain.spi;

import com.noval.gateway.domain.model.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GatewayProvider 默认实现的模型标识约定单测：
 * 平台/模型ID、平台:模型ID、裸模型ID 三种写法统一在接口层解析。
 */
class GatewayProviderModelIdTest {

    private static final List<ModelSpec> OPENAI_MODELS = Collections.unmodifiableList(Arrays.asList(
            new ModelSpec("gpt-4o", "GPT-4o", ProviderType.OPENAI,
                    EnumSet.of(Capability.CHAT, Capability.VISION)),
            new ModelSpec("dall-e-3", "DALL-E 3", ProviderType.OPENAI,
                    EnumSet.of(Capability.IMAGE_GEN))
    ));

    private static final List<ModelSpec> OPENCODE_MODELS = Collections.singletonList(
            new ModelSpec("OPENCODE/big-pickle", "Big Pickle", ProviderType.OPENCODE,
                    EnumSet.of(Capability.CHAT)));

    private final GatewayProvider openAi = stub(ProviderType.OPENAI, OPENAI_MODELS, null);
    private final GatewayProvider openCode = stub(ProviderType.OPENCODE, OPENCODE_MODELS, null);
    private final GatewayProvider grsai = stub(ProviderType.GRSATI, OPENAI_MODELS,
            new LinkedHashSet<>(Arrays.asList("GRSAI", "GRSATI")));

    @Test
    void supportsModel_acceptsSlashColonAndBareForms() {
        assertTrue(openAi.supportsModel("OPENAI/gpt-4o"));
        assertTrue(openAi.supportsModel("OPENAI:gpt-4o"));
        assertTrue(openAi.supportsModel("gpt-4o"));
    }

    @Test
    void supportsModel_platformPrefixIsCaseInsensitive_modelIdIsNot() {
        assertTrue(openAi.supportsModel("openai/gpt-4o"));
        assertTrue(openAi.supportsModel("OpenAi:dall-e-3"));
        assertFalse(openAi.supportsModel("OPENAI/GPT-4O"));
    }

    @Test
    void supportsModel_rejectsForeignPlatformEmptyAndUnknownIds() {
        assertFalse(openAi.supportsModel("GRSAI/gpt-4o"));
        assertFalse(openAi.supportsModel("CLAUDE:gpt-4o"));
        assertFalse(openAi.supportsModel("OPENAI/"));
        assertFalse(openAi.supportsModel("OPENAI"));
        assertFalse(openAi.supportsModel("OPENAI/gpt-4o/extra"));
        assertFalse(openAi.supportsModel("unknown-model"));
        assertFalse(openAi.supportsModel(""));
        assertFalse(openAi.supportsModel(null));
    }

    @Test
    void supportsModel_handlesCatalogIdsThatAlreadyCarryPlatformPrefix() {
        // OpenCode 目录里的 ModelSpec id 自带 "OPENCODE/" 前缀
        assertTrue(openCode.supportsModel("OPENCODE/big-pickle"));
        assertTrue(openCode.supportsModel("opencode:big-pickle"));
        assertTrue(openCode.supportsModel("big-pickle"));
        assertFalse(openCode.supportsModel("OPENAI/big-pickle"));
    }

    @Test
    void supportsModel_honoursPlatformAliases() {
        assertTrue(grsai.supportsModel("GRSAI/gpt-4o"));
        assertTrue(grsai.supportsModel("GRSATI:gpt-4o"));
        assertTrue(grsai.supportsModel("grsai/gpt-4o"));
        assertFalse(grsai.supportsModel("OPENAI/gpt-4o"));
    }

    @Test
    void findModel_returnsMatchingSpecForCapabilityChecks() {
        ModelSpec spec = openAi.findModel("OPENAI/dall-e-3");
        assertNotNull(spec);
        assertTrue(spec.supportsCapability(Capability.IMAGE_GEN));
        assertFalse(spec.supportsCapability(Capability.CHAT));
        assertNull(openAi.findModel("OPENAI/gpt-5"));
    }

    @Test
    void resolveBareModelId_stripsOnlyOwnPlatformPrefix() {
        assertEquals("gpt-4o", openAi.resolveBareModelId("OPENAI/gpt-4o"));
        assertEquals("gpt-4o", openAi.resolveBareModelId("OPENAI:gpt-4o"));
        assertEquals("gpt-4o", openAi.resolveBareModelId("gpt-4o"));
        assertNull(openAi.resolveBareModelId("CLAUDE/gpt-4o"));
        assertNull(openAi.resolveBareModelId("OPENAI/"));
        assertNull(openAi.resolveBareModelId(null));
    }

    @Test
    void resolveBareImageModel_prefersCommandModelThenRoutedModelThenFallback() {
        assertEquals("gpt-4o", openAi.resolveBareImageModel("OPENAI/gpt-4o", "dall-e-3", "dall-e-2"));
        assertEquals("dall-e-3", openAi.resolveBareImageModel(null, "OPENAI/dall-e-3", "dall-e-2"));
        assertEquals("dall-e-2", openAi.resolveBareImageModel(null, null, "dall-e-2"));
        assertEquals("dall-e-2", openAi.resolveBareImageModel("CLAUDE/gpt-4o", null, "dall-e-2"));
    }

    private static GatewayProvider stub(ProviderType type, List<ModelSpec> models, Set<String> platformNames) {
        return new GatewayProvider() {
            @Override
            public ProviderType getProviderType() {
                return type;
            }

            @Override
            public List<ModelSpec> getSupportedModels() {
                return models;
            }

            @Override
            public Set<Capability> getSupportedCapabilities() {
                return EnumSet.of(Capability.CHAT);
            }

            @Override
            public Set<String> getModelPlatformNames() {
                return platformNames != null ? platformNames : GatewayProvider.super.getModelPlatformNames();
            }

            @Override
            public ChatResult chat(ChatCommand command, String modelName) {
                return ChatResult.builder().error("stub").build();
            }

            @Override
            public void chatStream(ChatCommand command, String modelName,
                                   Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError) {
                onError.accept(new UnsupportedOperationException("stub"));
            }

            @Override
            public ImageGenResult imageGen(ImageGenCommand command, String modelName) {
                return ImageGenResult.builder().error("stub").build();
            }
        };
    }
}
