package com.noval.gateway.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Provider configuration loaded from application.yml.
 *
 * gateway:
 *   providers:
 *     openai:
 *       api-key: sk-xxx
 *       base-url: https://api.openai.com
 *     claude:
 *       api-key: sk-ant-xxx
 *       base-url: https://api.anthropic.com
 *     google:
 *       api-key: xxx
 *       base-url: https://generativelanguage.googleapis.com
 *     deepseek:
 *       api-key: sk-xxx
 *       base-url: https://api.deepseek.com
 *       models:                       # 不配置时使用 Provider 内置默认模型清单
 *         - id: deepseek-chat
 *           name: DeepSeek Chat
 *           capabilities: [CHAT, VISION]
 *         - id: deepseek-reasoner
 *           capabilities: [CHAT]
 */
@Configuration
@ConfigurationProperties(prefix = "gateway")
public class ProviderConfig {

    private Map<String, ProviderSettings> providers = new HashMap<>();

    public Map<String, ProviderSettings> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, ProviderSettings> providers) {
        this.providers = providers;
    }

    public ProviderSettings getProvider(String name) {
        return providers.get(name.toLowerCase());
    }

    public static class ProviderSettings {
        private String apiKey;
        private String baseUrl;
        private String password;
        private String variant;
        private Long connectTimeoutMs;
        private Long readTimeoutMs;
        private Long modelRefreshMs;
        /**
         * 该 Provider 支持的模型清单（yml: models）。为空时由 Provider 使用内置默认清单。
         */
        private List<ModelSettings> models = new ArrayList<>();

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getVariant() {
            return variant;
        }

        public void setVariant(String variant) {
            this.variant = variant;
        }

        public Long getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(Long connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public Long getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(Long readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public Long getModelRefreshMs() {
            return modelRefreshMs;
        }

        public void setModelRefreshMs(Long modelRefreshMs) {
            this.modelRefreshMs = modelRefreshMs;
        }

        public List<ModelSettings> getModels() {
            return models;
        }

        public void setModels(List<ModelSettings> models) {
            this.models = models;
        }
    }

    /**
     * 单个模型的 yml 配置。
     */
    public static class ModelSettings {
        /** 模型 ID，发往上游的 model 字段（不含平台前缀）。 */
        private String id;
        /** 展示名，缺省时使用 id。 */
        private String name;
        /** 能力列表，取值见 {@link com.noval.gateway.domain.model.Capability}，缺省为 CHAT。 */
        private List<String> capabilities = new ArrayList<>();

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public List<String> getCapabilities() {
            return capabilities;
        }

        public void setCapabilities(List<String> capabilities) {
            this.capabilities = capabilities;
        }
    }
}
