package com.noval.workbench.infrastructure.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ChatCommand;
import com.noval.gateway.domain.model.ChatResult;
import com.noval.gateway.domain.model.ImageComposeCommand;
import com.noval.gateway.domain.model.ImageGenCommand;
import com.noval.gateway.domain.model.ImageGenResult;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.model.ProviderType;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
import com.noval.gateway.infrastructure.tracing.langsmith.LangSmithRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * workbench 侧 LK888 Provider：与 gateway 的 Lk888Provider 行为一致，
 * 额外支持根据 ImageGenCommand.size 推导 aspect_ratio（不改动 gateway 源码）。
 */
public class WorkbenchLk888Provider implements GatewayProvider {

    private static final Logger log = LoggerFactory.getLogger(WorkbenchLk888Provider.class);
    private static final String PROVIDER_NAME = "LK888";

    private final ProviderConfig.ProviderSettings settings;
    private final RestTemplate restTemplate;
    private final ObjectMapper mapper;
    private final ProviderRequestLogger requestLogger;

    private static final List<ModelSpec> MODELS = Collections.unmodifiableList(Arrays.asList(
            new ModelSpec("tt-image-2.5", "TT Image 2.5", ProviderType.LK888,
                    EnumSet.of(Capability.IMAGE_GEN)),
            new ModelSpec("tt-image-2.6", "TT Image 2.6", ProviderType.LK888,
                    EnumSet.of(Capability.IMAGE_GEN)),
            new ModelSpec("banana-2.1", "Banana 2.1", ProviderType.LK888,
                    EnumSet.of(Capability.IMAGE_GEN)),
            new ModelSpec("gk-image-2.0", "GK Image 2.0", ProviderType.LK888,
                    EnumSet.of(Capability.IMAGE_GEN))
    ));

    public WorkbenchLk888Provider(ProviderConfig.ProviderSettings settings,
                                  ProviderRequestLogger requestLogger) {
        this.settings = settings;
        this.restTemplate = new RestTemplate();
        this.mapper = new ObjectMapper();
        this.requestLogger = requestLogger;
    }

    @Override
    public ProviderType getProviderType() {
        return ProviderType.LK888;
    }

    @Override
    public List<ModelSpec> getSupportedModels() {
        return MODELS;
    }

    @Override
    public Set<Capability> getSupportedCapabilities() {
        return EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_COMPOSE);
    }

    @Override
    public ChatResult chat(ChatCommand command, String modelName) {
        return ChatResult.builder()
                .error("LK888 does not support chat")
                .build();
    }

    @Override
    public void chatStream(ChatCommand command, String modelName,
                           Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError) {
        onError.accept(new UnsupportedOperationException("LK888 does not support streaming"));
    }

    @Override
    public ImageGenResult imageGen(ImageGenCommand command, String modelName) {
        long startTime = System.currentTimeMillis();
        LangSmithRun run = requestLogger.logImageGenRequestStart(PROVIDER_NAME, modelName, command);

        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", defaultIfEmpty(resolveBareModelId(modelName), "tt-image-2.5"));
            body.put("prompt", command.getPrompt());

            // LK888 API 参数：由 workbench 传入的 size 推导宽高比
            putIfPresent(body, "aspect_ratio", resolveAspectRatio(command.getSize()));
            putIfPresent(body, "resolution", "1K");
            putIfPresent(body, "quality", "auto");
            putIfPresent(body, "output_format", "png");
            putIfPresent(body, "background", "auto");

            HttpHeaders headers = buildHeaders();
            HttpEntity<String> entity = new HttpEntity<>(mapper.writeValueAsString(body), headers);

            ResponseEntity<String> resp = restTemplate.exchange(
                    settings.getBaseUrl() + "/v1/media/generate",
                    HttpMethod.POST,
                    entity,
                    String.class);

            JsonNode json = mapper.readTree(resp.getBody());
            String taskId = json.path("data").path("task_id").asText();

            if (taskId == null || taskId.isEmpty()) {
                long duration = System.currentTimeMillis() - startTime;
                String error = "Failed to get task_id from LK888";
                requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, error, run);
                return ImageGenResult.builder()
                        .error(error)
                        .build();
            }

            ImageGenResult result = pollTask(taskId, 60);
            long duration = System.currentTimeMillis() - startTime;

            if (result.isSuccess()) {
                requestLogger.logImageGenRequestSuccess(PROVIDER_NAME, modelName, duration,
                        result.getUrls().size(), run);
            } else {
                requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration,
                        result.getError(), run);
            }

            return result;

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = "LK888 image generation failed: " + e.getMessage();
            requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("LK888 image generation error", e);
            return ImageGenResult.builder()
                    .error(error)
                    .build();
        }
    }

    private ImageGenResult pollTask(String taskId, int maxWaitSeconds) {
        long deadline = System.currentTimeMillis() + maxWaitSeconds * 1000L;

        while (System.currentTimeMillis() < deadline) {
            try {
                HttpHeaders headers = buildHeaders();
                HttpEntity<Void> entity = new HttpEntity<>(headers);

                ResponseEntity<String> resp = restTemplate.exchange(
                        settings.getBaseUrl() + "/v1/media/status?task_id=" + taskId,
                        HttpMethod.GET,
                        entity,
                        String.class);

                JsonNode json = mapper.readTree(resp.getBody());
                String state = json.path("state").asText();
                boolean isFinal = json.path("is_final").asBoolean();

                if ("success".equals(state)) {
                    List<String> urls = new ArrayList<>();
                    JsonNode resultUrl = json.path("result_url");
                    if (!resultUrl.isMissingNode()) {
                        urls.add(resultUrl.asText());
                    }
                    JsonNode resultUrls = json.path("result_urls");
                    if (resultUrls.isArray()) {
                        for (JsonNode url : resultUrls) {
                            urls.add(url.asText());
                        }
                    }

                    return ImageGenResult.builder()
                            .id(taskId)
                            .urls(urls)
                            .build();

                } else if ("failed".equals(state)) {
                    String error = json.path("error").asText("Unknown error");
                    return ImageGenResult.builder()
                            .error("LK888 task failed: " + error)
                            .build();
                }

                if (isFinal) {
                    return ImageGenResult.builder()
                            .error("LK888 task ended with unexpected state: " + state)
                            .build();
                }

                Thread.sleep(3000);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ImageGenResult.builder()
                        .error("Task polling interrupted")
                        .build();
            } catch (Exception e) {
                log.error("Error polling task status", e);
                return ImageGenResult.builder()
                        .error("Error polling task: " + e.getMessage())
                        .build();
            }
        }

        return ImageGenResult.builder()
                .error("Task polling timeout after " + maxWaitSeconds + " seconds")
                .build();
    }

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(settings.getApiKey());
        return headers;
    }

    private String defaultIfEmpty(String val, String def) {
        return (val == null || val.isEmpty()) ? def : val;
    }

    private void putIfPresent(ObjectNode node, String key, String val) {
        if (val != null && !val.isEmpty()) {
            node.put(key, val);
        }
    }

    /**
     * 将 workbench 传入的尺寸或宽高比映射为 LK888 的 aspect_ratio。
     */
    static String resolveAspectRatio(String size) {
        if (size == null || size.trim().isEmpty()) {
            return "1:1";
        }
        String value = size.trim().toLowerCase();
        if (value.contains(":")) {
            return value;
        }
        switch (value) {
            case "1024x1792":
                return "9:16";
            case "1024x768":
                return "4:3";
            case "1024x1024":
                return "1:1";
            default:
                return "1:1";
        }
    }

    @Override
    public ImageGenResult imageCompose(ImageComposeCommand command, String modelName) {
        long startTime = System.currentTimeMillis();

        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", defaultIfEmpty(resolveBareModelId(command.getModel()), "tt-image-2.5"));
            body.put("prompt", command.getPrompt());
            body.put("aspect_ratio", defaultIfEmpty(command.getAspectRatio(), "3:4"));
            body.put("resolution", defaultIfEmpty(command.getResolution(), "2K"));

            ArrayNode imageArray = mapper.createArrayNode();
            for (String imageUrl : command.getImageUrls()) {
                imageArray.add(imageUrl);
            }
            body.set("image_urls", imageArray);

            body.put("quality", "auto");
            body.put("output_format", "png");

            String requestBody = mapper.writeValueAsString(body);

            LangSmithRun run = requestLogger.logImageComposeRequestStart(
                    PROVIDER_NAME, modelName, command, requestBody);

            HttpHeaders headers = buildHeaders();
            HttpEntity<String> entity = new HttpEntity<>(requestBody, headers);

            ResponseEntity<String> resp = restTemplate.exchange(
                    settings.getBaseUrl() + "/v1/media/generate",
                    HttpMethod.POST,
                    entity,
                    String.class);

            JsonNode json = mapper.readTree(resp.getBody());
            String taskId = json.path("data").path("task_id").asText();

            if (taskId == null || taskId.isEmpty()) {
                long duration = System.currentTimeMillis() - startTime;
                String error = "Failed to get task_id from LK888. Response: " + resp.getBody();
                requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, error, run);
                return ImageGenResult.builder()
                        .error(error)
                        .build();
            }

            ImageGenResult result = pollTask(taskId, 120);
            long duration = System.currentTimeMillis() - startTime;

            if (result.isSuccess()) {
                requestLogger.logImageComposeRequestSuccess(PROVIDER_NAME, modelName, duration,
                        result.getUrls().size(), run);
            } else {
                requestLogger.logImageComposeRequestError(PROVIDER_NAME, modelName, duration,
                        result.getError(), run);
            }

            return result;

        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = "LK888 image composition failed: " + e.getMessage();
            requestLogger.logImageComposeRequestError(PROVIDER_NAME, modelName, duration, error, null);
            log.error("LK888 image composition error", e);
            return ImageGenResult.builder()
                    .error(error)
                    .build();
        }
    }
}
