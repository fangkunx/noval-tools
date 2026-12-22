package com.noval.gateway.infrastructure.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.noval.gateway.domain.model.*;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
import com.noval.gateway.infrastructure.logging.TraceContext;
import com.noval.gateway.infrastructure.tracing.langsmith.LangSmithRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.*;
import java.util.function.Consumer;

/**
 * 火山引擎方舟（Volcengine Ark）Agent Plan 套餐 API Provider。
 * 端点与 OpenAI Chat Completions 协议兼容：
 * {base-url}/v3/chat/completions，默认 base-url 为 https://ark.cn-beijing.volces.com/api/plan
 * 注意：ark- 前缀的套餐密钥仅在 /api/plan 端点有效，打到标准 /api/v3 端点会返回 401。
 * model 必须使用 Agent Plan 套餐目录内的模型 ID（目录见
 * https://www.volcengine.com/docs/82379/2366394），目录外的 ID 会返回
 * 404 UnsupportedModel（"does not support the agent plan feature"）。
 * 支持模型：
 * - deepseek-v4-flash：通用对话模型
 * - deepseek-v4.1-flash：通用对话模型
 * - deepseek-v4-pro：推理模型，思维链通过 reasoning_content 返回，本网关不透出
 * 能力：CHAT（实测不支持视觉，image_url 不会被模型识别）
 *
 * 模型标识匹配规则（supportsModel，完全匹配）：
 * - 推荐格式 "平台/模型ID"，如 ARK/deepseek-v4.1-flash：按 "/" 分割，平台段必须为 ARK，
 *   模型段必须与 MODELS 中某个 id 完全一致
 * - 兼容裸模型 ID（如 deepseek-v4.1-flash），不带前缀时直接与 MODELS 比对
 * - 平台段不是 ARK（如 OPENAI/xxx）、模型段为空或目录中不存在均判定为不支持
 * - 发往方舟上游的请求体会剥除 "ARK/" 前缀，body.model 只保留套餐目录内的裸 ID
 */
public class ArkProvider implements GatewayProvider {

    private static final Logger log = LoggerFactory.getLogger(ArkProvider.class);
    private static final String PROVIDER_NAME = "ARK";
    private static final String DEFAULT_BASE_URL = "https://ark.cn-beijing.volces.com/api/plan";
    private static final String CHAT_PATH = "/v3/chat/completions";

    private static final List<ModelSpec> MODELS = Collections.unmodifiableList(Arrays.asList(
            new ModelSpec("deepseek-v4-flash", "DeepSeek V4 Flash (Ark)", ProviderType.ARK,
                    EnumSet.of(Capability.CHAT)),
            new ModelSpec("deepseek-v4.1-flash", "DeepSeek V4.1 Flash (Ark)", ProviderType.ARK,
                    EnumSet.of(Capability.CHAT)),
            new ModelSpec("deepseek-v4-pro", "DeepSeek V4 Pro (Ark)", ProviderType.ARK,
                    EnumSet.of(Capability.CHAT))
    ));

    private final ProviderConfig.ProviderSettings settings;
    private final RestTemplate restTemplate;
    private final ObjectMapper mapper;
    private final ProviderRequestLogger requestLogger;

    public ArkProvider(ProviderConfig.ProviderSettings settings, ProviderRequestLogger requestLogger) {
        this.settings = settings;
        this.restTemplate = new RestTemplate();
        this.mapper = new ObjectMapper();
        this.requestLogger = requestLogger;
    }

    @Override
    public ProviderType getProviderType() {
        return ProviderType.ARK;
    }

    @Override
    public List<ModelSpec> getSupportedModels() {
        return MODELS;
    }

    @Override
    public Set<Capability> getSupportedCapabilities() {
        return EnumSet.of(Capability.CHAT);
    }

    @Override
    public boolean supportsModel(String modelId) {
        String bareId = parseBareModelId(modelId);
        return bareId != null && MODELS.stream().anyMatch(m -> m.getId().equals(bareId));
    }

    @Override
    public ChatResult chat(ChatCommand command, String modelName) {
        TraceContext.setModel(modelName);
        long startTime = System.currentTimeMillis();

        LangSmithRun run = requestLogger.logChatRequestStart(PROVIDER_NAME, modelName, command);

        // 剥除 "ARK/" 平台前缀，上游只接受套餐目录内的裸模型 ID
        String upstreamModel = parseBareModelId(modelName);
        if (upstreamModel == null) {
            String error = "Unsupported ARK model: " + modelName;
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, 0, error, run);
            return ChatResult.builder().error(error).build();
        }

        try {
            ObjectNode body = buildChatRequestBody(command, upstreamModel);
            body.put("stream", false);

            ResponseEntity<String> resp = doPost(getBaseUrl() + CHAT_PATH, body);
            JsonNode json = mapper.readTree(resp.getBody());

            ChatResult result = parseChatResponse(json);
            long duration = System.currentTimeMillis() - startTime;

            if (result.isSuccess()) {
                requestLogger.logChatRequestSuccess(PROVIDER_NAME, modelName, duration, result.getContent(), run);
            } else {
                requestLogger.logChatRequestError(PROVIDER_NAME, modelName, duration, result.getError(), run);
            }

            return result;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = extractErrorMessage(e);
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("Ark chat error", e);
            return ChatResult.builder().error(error).build();
        }
    }

    @Override
    public void chatStream(ChatCommand command, String modelName,
                           Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError) {
        TraceContext.setModel(modelName);
        long startTime = System.currentTimeMillis();

        LangSmithRun run = requestLogger.logChatRequestStart(PROVIDER_NAME, modelName, command);

        // 剥除 "ARK/" 平台前缀，上游只接受套餐目录内的裸模型 ID
        String upstreamModel = parseBareModelId(modelName);
        if (upstreamModel == null) {
            String error = "Unsupported ARK model: " + modelName;
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, 0, error, run);
            onError.accept(new RuntimeException(error));
            return;
        }

        try {
            ObjectNode body = buildChatRequestBody(command, upstreamModel);
            body.put("stream", true);

            HttpHeaders headers = buildHeaders();

            restTemplate.execute(
                    getBaseUrl() + CHAT_PATH,
                    HttpMethod.POST,
                    req -> {
                        req.getHeaders().putAll(headers);
                        mapper.writeValue(req.getBody(), body);
                    },
                    response -> {
                        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                                new java.io.InputStreamReader(response.getBody()))) {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                if (line.startsWith("data: ")) {
                                    String data = line.substring(6).trim();
                                    if ("[DONE]".equals(data)) {
                                        long duration = System.currentTimeMillis() - startTime;
                                        requestLogger.logChatRequestSuccess(PROVIDER_NAME, modelName, duration, "[stream completed]", run);
                                        break;
                                    }
                                    JsonNode chunk = mapper.readTree(data);
                                    ChatStreamChunk streamChunk = parseStreamChunk(chunk);
                                    if (streamChunk != null) {
                                        onChunk.accept(streamChunk);
                                    }
                                }
                            }
                        }
                        return null;
                    }
            );
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = extractErrorMessage(e);
            requestLogger.logChatRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("Ark stream error", e);
            onError.accept(new RuntimeException(error, e));
        }
    }

    @Override
    public ImageGenResult imageGen(ImageGenCommand command, String modelName) {
        TraceContext.setModel(modelName);
        LangSmithRun run = requestLogger.logImageGenRequestStart(PROVIDER_NAME, modelName, command);
        String error = "Ark provider does not support image generation";
        requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, 0, error, run);
        return ImageGenResult.builder().error(error).build();
    }

    // --- Private helpers ---

    /**
     * 解析 "平台/模型ID" 形式的模型标识（如 ARK/deepseek-v4.1-flash）。
     * - 不含 "/"：视为裸模型 ID，原样返回（向后兼容）
     * - 含 "/"：平台段必须与 PROVIDER_NAME 完全一致（大小写敏感），返回 "/" 后的模型段
     * - 入参为空、平台段不是 ARK 或模型段为空时返回 null
     */
    private String parseBareModelId(String modelId) {
        if (modelId == null || modelId.isEmpty()) {
            return null;
        }
        int slash = modelId.indexOf('/');
        if (slash < 0) {
            return modelId;
        }
        if (!PROVIDER_NAME.equals(modelId.substring(0, slash))) {
            return null;
        }
        String bareId = modelId.substring(slash + 1);
        return bareId.isEmpty() ? null : bareId;
    }

    private String getBaseUrl() {
        String baseUrl = settings.getBaseUrl();
        if (baseUrl == null || baseUrl.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private ObjectNode buildChatRequestBody(ChatCommand command, String modelName) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", modelName);

        ArrayNode msgs = body.putArray("messages");
        for (ChatCommand.Message msg : command.getMessages()) {
            ObjectNode msgNode = msgs.addObject();
            msgNode.put("role", msg.getRole());

            // Check if we need content parts (vision) or simple string
            boolean hasImage = msg.getContent().stream()
                    .anyMatch(p -> p.getType() == ChatCommand.ContentPart.Type.IMAGE_URL);

            if (hasImage) {
                ArrayNode contentParts = msgNode.putArray("content");
                for (ChatCommand.ContentPart part : msg.getContent()) {
                    ObjectNode partNode = contentParts.addObject();
                    if (part.getType() == ChatCommand.ContentPart.Type.TEXT) {
                        partNode.put("type", "text");
                        partNode.put("text", part.getText());
                    } else {
                        partNode.put("type", "image_url");
                        ObjectNode imageUrl = partNode.putObject("image_url");
                        imageUrl.put("url", part.getImageUrl());
                    }
                }
            } else {
                msgNode.put("content", msg.getTextContent());
            }
        }

        if (command.getTemperature() != null) {
            body.put("temperature", command.getTemperature());
        }
        if (command.getMaxTokens() != null) {
            body.put("max_tokens", command.getMaxTokens());
        }

        return body;
    }

    private ChatResult parseChatResponse(JsonNode json) {
        JsonNode errorNode = json.path("error");
        if (!errorNode.isMissingNode()) {
            String errorMsg = errorNode.isObject() ?
                    errorNode.path("message").asText(errorNode.toString()) :
                    errorNode.asText("Unknown error");
            return ChatResult.builder().error(errorMsg).build();
        }

        String id = json.path("id").asText();
        JsonNode choices = json.path("choices");
        if (choices.isEmpty()) {
            return ChatResult.builder().error("No choices in response").build();
        }

        String finishReason = choices.get(0).path("finish_reason").asText(null);
        String content = choices.get(0).path("message").path("content").asText("");

        ChatResult.UsageInfo usage = null;
        JsonNode usageNode = json.path("usage");
        if (!usageNode.isMissingNode()) {
            usage = new ChatResult.UsageInfo(
                    usageNode.path("prompt_tokens").asInt(),
                    usageNode.path("completion_tokens").asInt(),
                    usageNode.path("total_tokens").asInt()
            );
        }

        return ChatResult.builder()
                .id(id)
                .content(content)
                .finishReason(finishReason)
                .usage(usage)
                .build();
    }

    /**
     * 解析 SSE chunk。Ark 推理模型在思维链阶段只发 reasoning_content，content 为空串，
     * 这类 chunk 对客户端无意义，返回 null 跳过（finish_reason chunk 仍保留）。
     */
    private ChatStreamChunk parseStreamChunk(JsonNode json) {
        JsonNode choices = json.path("choices");
        if (choices.isEmpty()) {
            return null;
        }

        String id = json.path("id").asText();
        JsonNode firstChoice = choices.get(0);
        JsonNode delta = firstChoice.path("delta");
        String content = delta.path("content").asText(null);
        String finishReason = firstChoice.path("finish_reason").asText(null);

        boolean hasContent = content != null && !content.isEmpty();
        if (!hasContent && finishReason == null) {
            return null;
        }

        return new ChatStreamChunk(id, hasContent ? content : null, finishReason, null);
    }

    /**
     * Ark 错误响应为 4xx/5xx + {"error":{"code":"...","message":"..."}}，
     * 优先提取其中的 message，失败时回退到异常自身信息。
     */
    private String extractErrorMessage(Exception e) {
        if (e instanceof HttpStatusCodeException) {
            String responseBody = ((HttpStatusCodeException) e).getResponseBodyAsString();
            if (responseBody != null && !responseBody.isEmpty()) {
                try {
                    JsonNode errorNode = mapper.readTree(responseBody).path("error");
                    if (!errorNode.isMissingNode()) {
                        String message = errorNode.isObject() ?
                                errorNode.path("message").asText(null) : errorNode.asText(null);
                        if (message != null && !message.isEmpty()) {
                            return message;
                        }
                    }
                    return responseBody;
                } catch (Exception parseEx) {
                    log.debug("Failed to parse Ark error body", parseEx);
                }
            }
        }
        return e.getMessage();
    }

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(settings.getApiKey());
        return headers;
    }

    private ResponseEntity<String> doPost(String url, ObjectNode body) throws Exception {
        HttpHeaders headers = buildHeaders();
        HttpEntity<String> entity = new HttpEntity<>(mapper.writeValueAsString(body), headers);
        return restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
    }
}
