package com.noval.gateway.infrastructure.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ChatCommand;
import com.noval.gateway.domain.model.ChatResult;
import com.noval.gateway.domain.model.ImageGenCommand;
import com.noval.gateway.domain.model.ImageGenResult;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.model.ProviderType;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
import com.noval.gateway.infrastructure.logging.TraceContext;
import com.noval.gateway.infrastructure.opencode.OpenCodeClient;
import com.noval.gateway.infrastructure.opencode.OpenCodeException;
import com.noval.gateway.infrastructure.opencode.OpenCodeModelCatalog;
import com.noval.gateway.infrastructure.tracing.langsmith.LangSmithRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * OpenCode local server provider.
 *
 * Calls a locally running `opencode serve --port 4444` through the v2 HTTP API:
 * - one-shot generation via an isolated session (same path as the local web UI)
 * - dynamic free-model catalog: GET /api/model (with static v2.4.2 fallback)
 *
 * Text-only (CHAT) provider; image requests are rejected explicitly. Upstream failures
 * are passed through without retry or fallback to other providers.
 */
public class OpenCodeProvider implements GatewayProvider {

    private static final Logger log = LoggerFactory.getLogger(OpenCodeProvider.class);
    private static final String PROVIDER_NAME = "OPENCODE";
    private static final String PROVIDER_PREFIX = "OPENCODE";
    private static final String IMAGE_UNSUPPORTED_ERROR =
            "OpenCode provider does not support image content (CHAT only)";

    private final ProviderConfig.ProviderSettings settings;
    private final ProviderRequestLogger requestLogger;
    private final OpenCodeClient client;
    private final OpenCodeModelCatalog catalog;

    public OpenCodeProvider(ProviderConfig.ProviderSettings settings,
                            ProviderRequestLogger requestLogger,
                            ObjectMapper mapper) {
        this.settings = settings != null ? settings : new ProviderConfig.ProviderSettings();
        this.requestLogger = requestLogger;
        ObjectMapper actualMapper = mapper != null ? mapper : new ObjectMapper();
        this.client = new OpenCodeClient(this.settings, actualMapper);
        long refreshMs = this.settings.getModelRefreshMs() != null
                ? this.settings.getModelRefreshMs() : OpenCodeModelCatalog.DEFAULT_REFRESH_MS;
        this.catalog = new OpenCodeModelCatalog(this.client, refreshMs);
    }

    @Override
    public ProviderType getProviderType() {
        return ProviderType.OPENCODE;
    }

    @Override
    public List<ModelSpec> getSupportedModels() {
        return catalog.getSupportedModels();
    }

    @Override
    public Set<Capability> getSupportedCapabilities() {
        return EnumSet.of(Capability.CHAT);
    }

    @Override
    public boolean supportsModel(String modelId) {
        String bareId = parseBareModelId(modelId);
        return bareId != null && catalog.containsModel(bareId);
    }

    @Override
    public ChatResult chat(ChatCommand command, String modelName) {
        TraceContext.setModel(modelName);
        long startTime = System.currentTimeMillis();
        LangSmithRun run = requestLogger.logChatRequestStart(PROVIDER_NAME, modelName, command);

        String upstreamModel = parseBareModelId(modelName);
        if (upstreamModel == null) {
            String error = "Unsupported OPENCODE model: " + modelName;
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, 0, error, run);
            return ChatResult.builder().error(error).build();
        }

        if (containsImage(command)) {
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, 0, IMAGE_UNSUPPORTED_ERROR, run);
            return ChatResult.builder().error(IMAGE_UNSUPPORTED_ERROR).build();
        }

        try {
            String prompt = buildPrompt(command);
            String text = client.generateText(upstreamModel, prompt);

            ChatResult result = ChatResult.builder()
                    .id("opencode-" + UUID.randomUUID())
                    .content(text)
                    .finishReason("stop")
                    .usage(null)
                    .build();
            long duration = System.currentTimeMillis() - startTime;
            requestLogger.logChatRequestSuccess(PROVIDER_NAME, modelName, duration, text, run);
            return result;
        } catch (OpenCodeException e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = e.getMessage();
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("OpenCode chat failed for model {}: {}", modelName, error, e);
            return ChatResult.builder().error(error).build();
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = "OpenCode request failed: " + e.getMessage();
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("OpenCode chat error", e);
            return ChatResult.builder().error(error).build();
        }
    }

    @Override
    public void chatStream(ChatCommand command, String modelName,
                           Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError) {
        // Session-based generation returns the complete text; emit it as a single pseudo-stream chunk.
        ChatResult result = chat(command, modelName);
        if (result.isSuccess()) {
            onChunk.accept(new ChatStreamChunk(
                    result.getId(), result.getContent(), result.getFinishReason(), result.getUsage()));
        } else {
            onError.accept(new RuntimeException(result.getError()));
        }
    }

    @Override
    public ImageGenResult imageGen(ImageGenCommand command, String modelName) {
        TraceContext.setModel(modelName);
        LangSmithRun run = requestLogger.logImageGenRequestStart(PROVIDER_NAME, modelName, command);
        String error = "OpenCode provider does not support image generation";
        requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, 0, error, run);
        return ImageGenResult.builder().error(error).build();
    }

    // --- Package-private helpers (also covered by unit tests) ---

    /**
     * Accepts OPENCODE/<id>, opencode/<id> (case-insensitive provider prefix), and bare <id>.
     * Returns the bare OpenCode model id, or null for other provider prefixes / empty ids.
     */
    static String parseBareModelId(String modelId) {
        if (modelId == null || modelId.isEmpty()) {
            return null;
        }
        int slash = modelId.indexOf('/');
        if (slash < 0) {
            return modelId;
        }
        if (!PROVIDER_PREFIX.equalsIgnoreCase(modelId.substring(0, slash))) {
            return null;
        }
        String bareId = modelId.substring(slash + 1);
        return bareId.isEmpty() ? null : bareId;
    }

    static boolean containsImage(ChatCommand command) {
        if (command == null || command.getMessages() == null) {
            return false;
        }
        for (ChatCommand.Message msg : command.getMessages()) {
            for (ChatCommand.ContentPart part : msg.getContent()) {
                if (part.getType() == ChatCommand.ContentPart.Type.IMAGE_URL) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Single user text message -> raw text; otherwise join role-labelled blocks with blank lines.
     */
    static String buildPrompt(ChatCommand command) {
        List<ChatCommand.Message> messages = command.getMessages();
        if (messages.size() == 1) {
            ChatCommand.Message only = messages.get(0);
            if ("user".equalsIgnoreCase(only.getRole())) {
                return only.getTextContent();
            }
        }

        StringBuilder sb = new StringBuilder();
        for (ChatCommand.Message msg : messages) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            String role = msg.getRole() != null ? msg.getRole() : "";
            sb.append("[").append(role).append("]\n");
            sb.append(msg.getTextContent());
        }
        return sb.toString();
    }
}
