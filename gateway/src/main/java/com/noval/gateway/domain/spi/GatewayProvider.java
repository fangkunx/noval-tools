package com.noval.gateway.domain.spi;

import com.noval.gateway.domain.model.*;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Service Provider Interface for AI gateway backends.
 * Each AI provider (OpenAI, Claude, Google, etc.) implements this interface.
 * Spring auto-discovers implementations via @Component.
 *
 * <p>模型标识约定：客户端可以传 {@code 平台/模型ID}、{@code 平台:模型ID} 或裸 {@code 模型ID}，
 * 平台段大小写不敏感，模型段与原目录 ID 完全匹配。前缀的解析与匹配统一由本接口的
 * {@link #resolveBareModelId(String)} / {@link #findModel(String)} / {@link #supportsModel(String)}
 * 完成，Provider 实现只需声明 {@link #getSupportedModels()} 与
 * {@link #getModelPlatformNames()}（默认取 {@link ProviderType} 名称）。</p>
 */
public interface GatewayProvider {

    /**
     * Which provider type this implementation handles.
     */
    ProviderType getProviderType();

    /**
     * Models supported by this provider.
     */
    List<ModelSpec> getSupportedModels();

    /**
     * Capabilities supported by this provider (union of all models' capabilities).
     */
    Set<Capability> getSupportedCapabilities();

    /**
     * 本 Provider 作为模型标识前缀接受的平台名，默认取 {@link ProviderType} 的枚举名。
     * 平台名与实际厂商名不一致时（如 Grsai 的 GRSATI/GRSAI）可覆盖并加入别名。
     * 匹配时大小写不敏感。
     */
    default Set<String> getModelPlatformNames() {
        return Collections.singleton(getProviderType().name());
    }

    /**
     * 剥除模型标识中的平台前缀，得到上游/目录使用的裸模型 ID。
     * <ul>
     *   <li>{@code "PLATFORM/modelId"} 或 {@code "PLATFORM:modelId"}：平台名命中本 Provider 时返回 {@code modelId}</li>
     *   <li>不带分隔符：视为裸模型 ID，原样返回（向后兼容）</li>
     *   <li>属于其它平台、模型段为空或入参为空：返回 {@code null}</li>
     * </ul>
     */
    default String resolveBareModelId(String modelId) {
        return stripModelPlatformPrefix(modelId, getModelPlatformNames());
    }

    /**
     * 按 {@link #resolveBareModelId(String)} 的规则查找本 Provider 目录中的模型。
     *
     * @return 命中的 {@link ModelSpec}；模型不存在或前缀属于其它平台时返回 {@code null}
     */
    default ModelSpec findModel(String modelId) {
        String bareId = resolveBareModelId(modelId);
        if (bareId == null) {
            return null;
        }
        for (ModelSpec spec : getSupportedModels()) {
            if (spec != null && spec.getId() != null
                    && bareId.equals(bareCatalogModelId(spec.getId(), getModelPlatformNames()))) {
                return spec;
            }
        }
        return null;
    }

    /**
     * Check if this provider supports a specific model.
     * Accepts "平台/模型ID", "平台:模型ID" and bare model ids; see {@link #resolveBareModelId(String)}.
     */
    default boolean supportsModel(String modelId) {
        return findModel(modelId) != null;
    }

    /**
     * 图片类请求的裸模型 ID：优先命令行指定的模型，其次路由选定的模型，都不可用时用兜底值。
     * 两者都可能带平台前缀，统一在这里剥除。
     */
    default String resolveBareImageModel(String commandModel, String routedModel, String fallback) {
        String bareId = resolveBareModelId(commandModel);
        if (bareId == null) {
            bareId = resolveBareModelId(routedModel);
        }
        return bareId != null ? bareId : fallback;
    }

    /**
     * 解析模型标识中「平台 + 分隔符 + 模型ID」的通用实现，{@link #resolveBareModelId(String)} 的底层逻辑。
     *
     * @param modelId       原始模型标识
     * @param platformNames 该 Provider 接受的平台名（大小写不敏感）
     * @return 裸模型 ID；入参为空、前缀属于其它平台或模型段为空时返回 {@code null}
     */
    static String stripModelPlatformPrefix(String modelId, Collection<String> platformNames) {
        if (modelId == null) {
            return null;
        }
        String candidate = modelId.trim();
        if (candidate.isEmpty()) {
            return null;
        }
        int separator = modelPlatformSeparatorIndex(candidate);
        if (separator < 0) {
            return candidate;
        }
        String bareId = candidate.substring(separator + 1).trim();
        if (bareId.isEmpty()) {
            return null;
        }
        return isPlatformName(candidate.substring(0, separator), platformNames) ? bareId : null;
    }

    /**
     * 目录内模型 ID 的裸形式：仅当自带的前缀属于本 Provider 时剥除，
     * 其它情况（含模型 ID 自身带分隔符）原样返回。用于 {@link #findModel(String)} 比对。
     */
    static String bareCatalogModelId(String modelId, Collection<String> platformNames) {
        if (modelId == null) {
            return null;
        }
        String candidate = modelId.trim();
        int separator = modelPlatformSeparatorIndex(candidate);
        if (separator < 0) {
            return candidate;
        }
        if (!isPlatformName(candidate.substring(0, separator), platformNames)) {
            return candidate;
        }
        String bareId = candidate.substring(separator + 1).trim();
        return bareId.isEmpty() ? null : bareId;
    }

    /**
     * 平台段与模型段之间的分隔符位置，支持 {@code /} 与 {@code :}。
     */
    static int modelPlatformSeparatorIndex(String modelId) {
        for (int i = 0; i < modelId.length(); i++) {
            char c = modelId.charAt(i);
            if (c == '/' || c == ':') {
                return i;
            }
        }
        return -1;
    }

    static boolean isPlatformName(String platform, Collection<String> platformNames) {
        if (platform == null || platformNames == null) {
            return false;
        }
        String candidate = platform.trim();
        for (String name : platformNames) {
            if (name != null && name.equalsIgnoreCase(candidate)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Submit a chat/vision request (non-streaming).
     */
    ChatResult chat(ChatCommand command, String modelName);

    /**
     * Submit a chat/vision request (streaming).
     * The callback receives ChatStreamChunk for each chunk.
     */
    void chatStream(ChatCommand command, String modelName, Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError);

    /**
     * Submit an image generation request.
     */
    ImageGenResult imageGen(ImageGenCommand command, String modelName);

    /**
     * Submit an image edit request (image-to-image).
     * Default implementation returns unsupported error.
     */
    default ImageGenResult imageEdit(ImageEditCommand command, String modelName) {
        return ImageGenResult.builder().error("Image editing not supported by this provider").build();
    }

    /**
     * Submit an image composition request (multi-image to grid).
     * Default implementation returns unsupported error.
     */
    default ImageGenResult imageCompose(ImageComposeCommand command, String modelName) {
        return ImageGenResult.builder().error("Image composition not supported by this provider").build();
    }

    /**
     * Represents a single chunk in a streaming response.
     */
    class ChatStreamChunk {
        private final String id;
        private final String content;
        private final String finishReason;
        private final ChatResult.UsageInfo usage;

        public ChatStreamChunk(String id, String content, String finishReason, ChatResult.UsageInfo usage) {
            this.id = id;
            this.content = content;
            this.finishReason = finishReason;
            this.usage = usage;
        }

        public String getId() {
            return id;
        }

        public String getContent() {
            return content;
        }

        public String getFinishReason() {
            return finishReason;
        }

        public ChatResult.UsageInfo getUsage() {
            return usage;
        }
    }
}
