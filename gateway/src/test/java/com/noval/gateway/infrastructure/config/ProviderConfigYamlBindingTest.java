package com.noval.gateway.infrastructure.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 校验 application.yml 中 deepseek.models 段落能被 ProviderConfig 正确绑定。
 */
class ProviderConfigYamlBindingTest {

    @Test
    void deepseekModelsBindFromApplicationYml() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("application.yml", new ClassPathResource("application.yml"));
        MutablePropertySources propertySources = new MutablePropertySources();
        for (PropertySource<?> source : sources) {
            propertySources.addLast(source);
        }

        Binder binder = new Binder(ConfigurationPropertySources.from(propertySources),
                new PropertySourcesPlaceholdersResolver(propertySources));
        ProviderConfig config = binder.bind("gateway", Bindable.of(ProviderConfig.class))
                .orElseThrow(IllegalStateException::new);

        ProviderConfig.ProviderSettings deepseek = config.getProvider("deepseek");
        assertNotNull(deepseek);
        assertEquals(4, deepseek.getModels().size());
        assertEquals("deepseek-chat", deepseek.getModels().get(0).getId());
        assertEquals("DeepSeek Chat", deepseek.getModels().get(0).getName());
        assertEquals(Arrays.asList("CHAT", "VISION"), deepseek.getModels().get(0).getCapabilities());
        assertEquals("deepseek-reasoner", deepseek.getModels().get(3).getId());
        assertEquals(Collections.singletonList("CHAT"), deepseek.getModels().get(3).getCapabilities());
    }
}
