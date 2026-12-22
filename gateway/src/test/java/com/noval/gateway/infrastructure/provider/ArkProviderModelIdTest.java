package com.noval.gateway.infrastructure.provider;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ArkProvider "平台/模型ID" 前缀解析与完全匹配规则单测，不启动 Spring 上下文。
 */
class ArkProviderModelIdTest {

    private final ArkProvider provider = new ArkProvider(null, null);

    @Test
    void supportsModel_prefixedId_matchesCatalogModel() {
        assertTrue(provider.supportsModel("ARK/deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("ARK/deepseek-v4-flash"));
        assertTrue(provider.supportsModel("ARK/deepseek-v4-pro"));
    }

    @Test
    void supportsModel_bareId_remainsBackwardCompatible() {
        assertTrue(provider.supportsModel("deepseek-v4.1-flash"));
        assertTrue(provider.supportsModel("deepseek-v4-pro"));
    }

    @Test
    void supportsModel_wrongPlatformOrUnknownModel_rejected() {
        assertFalse(provider.supportsModel("OPENAI/deepseek-v4.1-flash"));
        assertFalse(provider.supportsModel("ark/deepseek-v4.1-flash"));
        assertFalse(provider.supportsModel("ARK/deepseek-flash"));
        assertFalse(provider.supportsModel("ARK/"));
        assertFalse(provider.supportsModel("ARK"));
        assertFalse(provider.supportsModel("ARK/deepseek-v4.1-flash/extra"));
        assertFalse(provider.supportsModel(""));
        assertFalse(provider.supportsModel(null));
    }

    @Test
    void parseBareModelId_stripsArkPrefixForUpstream() throws Exception {
        Method m = ArkProvider.class.getDeclaredMethod("parseBareModelId", String.class);
        m.setAccessible(true);

        assertEquals("deepseek-v4.1-flash", m.invoke(provider, "ARK/deepseek-v4.1-flash"));
        assertEquals("deepseek-v4-flash", m.invoke(provider, "deepseek-v4-flash"));
        assertNull(m.invoke(provider, "OPENAI/deepseek-v4.1-flash"));
        assertNull(m.invoke(provider, "ARK/"));
        assertNull(m.invoke(provider, ""));
        assertNull(m.invoke(provider, new Object[]{null}));
    }
}
