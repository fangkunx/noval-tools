package com.noval.gateway.infrastructure.provider;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ArkProvider "平台/模型ID" 前缀解析与完全匹配规则单测，不启动 Spring 上下文。
 * 前缀解析逻辑已统一抽取到 {@link com.noval.gateway.domain.spi.GatewayProvider}。
 */
class ArkProviderModelIdTest {

    private final ArkProvider provider = new ArkProvider(null, null);

    @Test
    void supportsModel_prefixedId_matchesCatalogModel() {
        assertTrue(provider.supportsModel("ARK/deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("ARK/deepseek-v4-flash"));
        assertTrue(provider.supportsModel("ARK:deepseek-v4-pro"));
    }

    @Test
    void supportsModel_platformPrefixIsCaseInsensitive() {
        assertTrue(provider.supportsModel("ark/deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("Ark/deepseek-v4.1-flash"));
    }

    @Test
    void supportsModel_bareId_remainsBackwardCompatible() {
        assertTrue(provider.supportsModel("deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("deepseek-v4-pro"));
    }

    @Test
    void supportsModel_wrongPlatformOrUnknownModel_rejected() {
        assertFalse(provider.supportsModel("OPENAI/deepseek-v4.1-flash"));
        assertFalse(provider.supportsModel("ARK/deepseek-flash"));
        assertFalse(provider.supportsModel("ARK/"));
        assertFalse(provider.supportsModel("ARK"));
        assertFalse(provider.supportsModel("ARK/deepseek-v4.1-flash/extra"));
        assertFalse(provider.supportsModel("ARK/DeepSeek-V4-Pro"));
        assertFalse(provider.supportsModel(""));
        assertFalse(provider.supportsModel(null));
    }

    @Test
    void resolveBareModelId_stripsArkPrefixForUpstream() {
        assertEquals("deepseek-v4.1-flash", provider.resolveBareModelId("ARK/deepseek-v4.1-flash"));
        assertEquals("deepseek-v4.1-flash", provider.resolveBareModelId("ARK:deepseek-v4.1-flash"));
        assertEquals("deepseek-v4-flash", provider.resolveBareModelId("deepseek-v4-flash"));
        assertNull(provider.resolveBareModelId("OPENAI/deepseek-v4.1-flash"));
        assertNull(provider.resolveBareModelId("ARK/"));
        assertNull(provider.resolveBareModelId(""));
        assertNull(provider.resolveBareModelId(null));
    }
}
