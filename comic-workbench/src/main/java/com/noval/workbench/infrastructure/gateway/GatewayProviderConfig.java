package com.noval.workbench.infrastructure.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
import com.noval.gateway.infrastructure.provider.ArkProvider;
import com.noval.gateway.infrastructure.provider.ClaudeProvider;
import com.noval.gateway.infrastructure.provider.DeepSeekProvider;
import com.noval.gateway.infrastructure.provider.GoogleProvider;
import com.noval.gateway.infrastructure.provider.GrsaiProvider;
import com.noval.gateway.infrastructure.provider.KlChatProvider;
import com.noval.gateway.infrastructure.provider.KlImageProvider;
import com.noval.gateway.infrastructure.provider.OpenAIProvider;
import com.noval.gateway.infrastructure.provider.OpenCodeProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * workbench 侧 Provider 装配：对应 gateway 的 ProviderBeanConfig，
 * 但 LK888 使用支持 aspect_ratio 的 WorkbenchLk888Provider。
 */
@Configuration
public class GatewayProviderConfig {

    @Bean
    public GatewayProvider openAIProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new OpenAIProvider(settingsOrDefault(config, "openai", "https://api.openai.com"),
                requestLogger);
    }

    @Bean
    public GatewayProvider claudeProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new ClaudeProvider(settingsOrDefault(config, "claude", "https://api.anthropic.com"),
                requestLogger);
    }

    @Bean
    public GatewayProvider googleProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new GoogleProvider(
                settingsOrDefault(config, "google", "https://generativelanguage.googleapis.com"),
                requestLogger);
    }

    @Bean
    public GatewayProvider deepSeekProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new DeepSeekProvider(settingsOrDefault(config, "deepseek", "https://api.deepseek.com"),
                requestLogger);
    }

    @Bean
    public GatewayProvider lk888Provider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new WorkbenchLk888Provider(
                settingsOrDefault(config, "lk888", "https://api.lk888.ai"), requestLogger);
    }

    @Bean
    public GatewayProvider grsaiProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new GrsaiProvider(settingsOrDefault(config, "grsai", "https://grsaiapi.com"),
                requestLogger);
    }

    @Bean
    public GatewayProvider klChatProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new KlChatProvider(settingsOrDefault(config, "kl-chat", "https://apikl.ai"),
                requestLogger);
    }

    @Bean
    public GatewayProvider klImageProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new KlImageProvider(settingsOrDefault(config, "kl-image", "https://apikl.ai"),
                requestLogger);
    }

    @Bean
    public GatewayProvider arkProvider(ProviderConfig config, ProviderRequestLogger requestLogger) {
        return new ArkProvider(
                settingsOrDefault(config, "ark", "https://ark.cn-beijing.volces.com/api/plan"),
                requestLogger);
    }

    @Bean
    public GatewayProvider openCodeProvider(ProviderConfig config,
                                            ProviderRequestLogger requestLogger,
                                            ObjectMapper objectMapper) {
        ProviderConfig.ProviderSettings settings = settingsOrDefault(config, "opencode", null);
        if (settings.getBaseUrl() == null || settings.getBaseUrl().isEmpty()) {
            settings.setBaseUrl("http://127.0.0.1:4444");
        }
        return new OpenCodeProvider(settings, requestLogger, objectMapper);
    }

    private ProviderConfig.ProviderSettings settingsOrDefault(ProviderConfig config,
                                                             String name,
                                                             String defaultBaseUrl) {
        ProviderConfig.ProviderSettings settings = config.getProvider(name);
        if (settings == null) {
            settings = new ProviderConfig.ProviderSettings();
        }
        if (defaultBaseUrl != null && (settings.getBaseUrl() == null || settings.getBaseUrl().isEmpty())) {
            settings.setBaseUrl(defaultBaseUrl);
        }
        return settings;
    }
}
