package com.noval.gateway.infrastructure.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.noval.gateway.domain.model.*;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
import com.noval.gateway.infrastructure.logging.TraceContext;
import com.noval.gateway.infrastructure.tracing.langsmith.LangSmithRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.*;
import java.util.function.Consumer;

/**
 * KL Image Provider (apikl.ai)
 * Supports: IMAGE_GEN, IMAGE_EDIT
 *
 * 图生图按 apikl 文档走 POST /v1/images/edits：multipart 表单，参考图字段为 image[]，支持多张参考图。
 * This provider uses a dedicated API key for image generation operations.
 * Configure via: gateway.providers.kl-image.api-key
 */
public class KlImageProvider implements GatewayProvider {

    private static final Logger log = LoggerFactory.getLogger(KlImageProvider.class);
    private static final String PROVIDER_NAME = "KL_IMAGE";
    private static final int CONNECT_TIMEOUT_MS = 30_000;
    // apikl 文档建议 4K/图生图请求 timeout 600s，读超时放宽到 10 分钟
    private static final int READ_TIMEOUT_MS = 600_000;

    /**
     * Supported models for image generation and editing.
     * KL model groups: https://docs.apikl.ai （GPT Image 系列支持 /v1/images/edits 图生图）
     */
    private static final List<ModelSpec> MODELS = Collections.unmodifiableList(Arrays.asList(
            new ModelSpec("dall-e-3", "DALL-E 3 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN)),
            new ModelSpec("dall-e-2", "DALL-E 2 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN)),
            new ModelSpec("gpt-image-1", "GPT Image 1 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            // gpt-image-2.5 系列（需使用生图分组 Key，均支持图生图）
            new ModelSpec("gpt-image-2.5", "GPT Image 2.5 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.5-flare", "GPT Image 2.5 Flare (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.5-sunburst", "GPT Image 2.5 Sunburst (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.5-flare-4k", "GPT Image 2.5 Flare 4K (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.5-sunburst-4k", "GPT Image 2.5 Sunburst 4K (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            // gpt-image-2.6 系列（apikl 文档 2026-12 新增，均支持图生图）
            new ModelSpec("gpt-image-2.6", "GPT Image 2.6 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.6-flare", "GPT Image 2.6 Flare (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.6-sunburst", "GPT Image 2.6 Sunburst (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.6-flare-4k", "GPT Image 2.6 Flare 4K (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("gpt-image-2.6-sunburst-4k", "GPT Image 2.6 Sunburst 4K (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            // gpt-image-2 系列
            new ModelSpec("gpt-image-2", "GPT Image 2 (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            // Flux 系列
            new ModelSpec("flux-pro", "Flux Pro (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("flux-dev", "Flux Dev (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT)),
            new ModelSpec("flux-schnell", "Flux Schnell (KL)", ProviderType.KL_IMAGE,
                    EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT))
    ));

    // gpt-image-2.5 系列默认 2K，4k 系列默认 4K
    private static final String DEFAULT_SIZE_2K = "2048x2048";
    private static final String DEFAULT_SIZE_4K = "3840x2160";

    private final ProviderConfig.ProviderSettings settings;
    private final RestTemplate restTemplate;
    private final ObjectMapper mapper;
    private final ProviderRequestLogger requestLogger;

    public KlImageProvider(ProviderConfig.ProviderSettings settings, ProviderRequestLogger requestLogger) {
        this.settings = settings;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        requestFactory.setReadTimeout(READ_TIMEOUT_MS);
        this.restTemplate = new RestTemplate(requestFactory);
        this.mapper = new ObjectMapper();
        this.requestLogger = requestLogger;
    }

    @Override
    public ProviderType getProviderType() {
        return ProviderType.KL_IMAGE;
    }

    @Override
    public List<ModelSpec> getSupportedModels() {
        return MODELS;
    }

    @Override
    public Set<Capability> getSupportedCapabilities() {
        return EnumSet.of(Capability.IMAGE_GEN, Capability.IMAGE_EDIT);
    }

    @Override
    public ChatResult chat(ChatCommand command, String modelName) {
        return ChatResult.builder().error("KL Image provider does not support chat. Use KL Chat provider.").build();
    }

    @Override
    public void chatStream(ChatCommand command, String modelName,
                           Consumer<ChatStreamChunk> onChunk, Consumer<Throwable> onError) {
        onError.accept(new UnsupportedOperationException("KL Image provider does not support chat"));
    }

    @Override
    public ImageGenResult imageGen(ImageGenCommand command, String modelName) {
        TraceContext.setModel(modelName);
        long startTime = System.currentTimeMillis();

        LangSmithRun run = requestLogger.logImageGenRequestStart(PROVIDER_NAME, modelName, command);

        try {
            ObjectNode body = mapper.createObjectNode();

            String model = resolveBareImageModel(command.getModel(), modelName, "dall-e-3");
            body.put("model", model);
            body.put("prompt", command.getPrompt());

            if (command.getN() != null) {
                body.put("n", command.getN());
            }
            // Apply default size based on model if not specified
            if (command.getSize() != null) {
                body.put("size", command.getSize());
            } else {
                body.put("size", getDefaultSize(model));
            }
            if (command.getResponseFormat() != null) {
                body.put("response_format", command.getResponseFormat());
            }

            ResponseEntity<String> resp = doPost(getBaseUrl() + "/v1/images/generations", body);
            JsonNode json = mapper.readTree(resp.getBody());

            String id = json.path("id").asText(json.path("created").asText());
            List<String> urls = new ArrayList<>();
            List<String> b64 = new ArrayList<>();
            collectResultImages(json, urls, b64);

            long duration = System.currentTimeMillis() - startTime;

            if (urls.isEmpty() && b64.isEmpty()) {
                String error = extractErrorMessage(json, "No images returned from KL");
                requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, error, run);
                return ImageGenResult.builder().error(error).build();
            }

            requestLogger.logImageGenRequestSuccess(PROVIDER_NAME, modelName, duration, urls.size() + b64.size(), run);

            return ImageGenResult.builder()
                    .id(id)
                    .urls(urls)
                    .base64Data(b64)
                    .build();
        } catch (HttpStatusCodeException e) {
            long duration = System.currentTimeMillis() - startTime;
            String error = extractHttpError(e);
            requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, error, run);
            log.error("KL Image gen error: {}", error);
            return ImageGenResult.builder().error(error).build();
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            requestLogger.logImageGenRequestError(PROVIDER_NAME, modelName, duration, e.getMessage(), run);
            log.error("KL Image gen error", e);
            return ImageGenResult.builder().error(e.getMessage()).build();
        }
    }

    @Override
    public ImageGenResult imageEdit(ImageEditCommand command, String modelName) {
        TraceContext.setModel(modelName);
        long startTime = System.currentTimeMillis();

        try {
            String model = resolveBareImageModel(command.getModel(), modelName, "gpt-image-1");
            List<String> referenceImages = command.getImages();
            if (referenceImages.isEmpty()) {
                return ImageGenResult.builder().error("At least one reference image is required").build();
            }

            MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
            parts.add("model", model);
            parts.add("prompt", command.getPrompt());
            if (command.getSize() != null && !command.getSize().trim().isEmpty()) {
                parts.add("size", command.getSize().trim());
            } else {
                parts.add("size", getDefaultSize(model));
            }
            if (command.getN() != null) {
                parts.add("n", String.valueOf(command.getN()));
            }
            if (command.getResponseFormat() != null && !command.getResponseFormat().trim().isEmpty()) {
                parts.add("response_format", command.getResponseFormat().trim());
            }
            // apikl 图生图：参考图用 multipart 字段 image[] 上传，多张就重复添加
            int index = 1;
            for (String image : referenceImages) {
                ResolvedImage resolved = resolveImage(image, index++);
                parts.add("image[]", toMultipartPart(resolved));
            }
            if (command.getMask() != null && !command.getMask().trim().isEmpty()) {
                ResolvedImage mask = resolveImage(command.getMask(), 0);
                parts.add("mask", toMultipartPart(mask));
            }

            ResponseEntity<String> resp = doPostMultipart(getBaseUrl() + "/v1/images/edits", parts);
            JsonNode json = mapper.readTree(resp.getBody());

            String id = json.path("id").asText(json.path("created").asText());
            List<String> urls = new ArrayList<>();
            List<String> b64 = new ArrayList<>();
            collectResultImages(json, urls, b64);

            long duration = System.currentTimeMillis() - startTime;
            if (urls.isEmpty() && b64.isEmpty()) {
                String error = extractErrorMessage(json, "No images returned from KL");
                log.error("KL Image edit error: {}", error);
                return ImageGenResult.builder().error(error).build();
            }
            log.info("KL Image edit success: model={}, refImages={}, images={}, durationMs={}",
                    model, referenceImages.size(), urls.size() + b64.size(), duration);
            return ImageGenResult.builder()
                    .id(id)
                    .urls(urls)
                    .base64Data(b64)
                    .build();
        } catch (HttpStatusCodeException e) {
            String error = extractHttpError(e);
            log.error("KL Image edit error: {}", error);
            return ImageGenResult.builder().error(error).build();
        } catch (Exception e) {
            log.error("KL Image edit error", e);
            return ImageGenResult.builder().error(e.getMessage()).build();
        }
    }

    // --- Private helpers ---

    private void collectResultImages(JsonNode json, List<String> urls, List<String> b64) {
        JsonNode dataArray = json.path("data");
        if (dataArray.isArray()) {
            for (JsonNode item : dataArray) {
                String url = item.path("url").asText(null);
                String b64Data = item.path("b64_json").asText(null);
                if (url != null && !url.isEmpty()) urls.add(url);
                if (b64Data != null && !b64Data.isEmpty()) b64.add(b64Data);
            }
        }
    }

    private HttpEntity<UploadImageResource> toMultipartPart(ResolvedImage image) {
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(image.mediaType);
        return new HttpEntity<>(new UploadImageResource(image.bytes, image.filename), partHeaders);
    }

    /**
     * 将参考图（http(s) URL、data URL 或纯 base64）解析为可上传的字节内容。
     */
    private ResolvedImage resolveImage(String source, int index) throws Exception {
        String value = source == null ? "" : source.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Reference image is empty");
        }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.USER_AGENT, "Mozilla/5.0 (compatible; noval-gateway/1.0)");
            ResponseEntity<byte[]> resp = restTemplate.exchange(value, HttpMethod.GET,
                    new HttpEntity<Void>(headers), byte[].class);
            byte[] bytes = resp.getBody();
            if (bytes == null || bytes.length == 0) {
                throw new IllegalStateException("参考图下载为空: " + value);
            }
            MediaType contentType = resp.getHeaders().getContentType();
            String mime = resolveMimeType(contentType != null ? contentType.toString() : null, bytes);
            return new ResolvedImage(bytes, buildFilename(value, index, mime), MediaType.parseMediaType(mime));
        }
        String base64 = value;
        String mime = null;
        if (value.startsWith("data:")) {
            int comma = value.indexOf(',');
            if (comma > 5) {
                String header = value.substring(5, comma);
                int semicolon = header.indexOf(';');
                mime = semicolon > 0 ? header.substring(0, semicolon) : header;
                base64 = value.substring(comma + 1);
            } else {
                throw new IllegalArgumentException("Invalid data URL image");
            }
        }
        byte[] bytes = Base64.getMimeDecoder().decode(base64);
        if (bytes.length == 0) {
            throw new IllegalStateException("参考图 base64 解码为空");
        }
        String resolvedMime = resolveMimeType(mime, bytes);
        return new ResolvedImage(bytes, "image-" + Math.max(index, 1) + extensionForMime(resolvedMime),
                MediaType.parseMediaType(resolvedMime));
    }

    private String resolveMimeType(String declared, byte[] bytes) {
        if (declared != null) {
            String lower = declared.toLowerCase(Locale.ROOT);
            if (lower.contains("image/png")) return "image/png";
            if (lower.contains("image/jpeg") || lower.contains("image/jpg")) return "image/jpeg";
            if (lower.contains("image/webp")) return "image/webp";
            if (lower.contains("image/gif")) return "image/gif";
        }
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "image/png";
        }
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        if (bytes.length >= 3 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') {
            return "image/gif";
        }
        return "image/png";
    }

    private String extensionForMime(String mime) {
        if ("image/jpeg".equals(mime)) return ".jpg";
        if ("image/webp".equals(mime)) return ".webp";
        if ("image/gif".equals(mime)) return ".gif";
        return ".png";
    }

    private String buildFilename(String url, int index, String mime) {
        String path = url;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || !name.contains(".")) {
            name = "image-" + Math.max(index, 1) + extensionForMime(mime);
        }
        return name;
    }

    private String extractErrorMessage(JsonNode json, String fallback) {
        if (json == null) {
            return fallback;
        }
        JsonNode errorNode = json.path("error");
        if (!errorNode.isMissingNode() && !errorNode.isNull()) {
            if (errorNode.isObject()) {
                String message = errorNode.path("message").asText("");
                return message.isEmpty() ? errorNode.toString() : "KL error: " + message;
            }
            return "KL error: " + errorNode.asText(fallback);
        }
        return fallback;
    }

    private String extractHttpError(HttpStatusCodeException e) {
        String body = e.getResponseBodyAsString();
        if (body != null && !body.trim().isEmpty()) {
            try {
                JsonNode json = mapper.readTree(body);
                String message = extractErrorMessage(json, "");
                if (!message.isEmpty()) {
                    return message;
                }
            } catch (Exception ignored) {
                // fall through to raw body
            }
            String trimmed = body.trim();
            if (trimmed.length() > 500) {
                trimmed = trimmed.substring(0, 500);
            }
            return "KL HTTP " + e.getRawStatusCode() + ": " + trimmed;
        }
        return "KL HTTP " + e.getRawStatusCode() + ": " + e.getStatusText();
    }

    private String getBaseUrl() {
        String baseUrl = settings.getBaseUrl();
        if (baseUrl == null || baseUrl.isEmpty()) {
            return "https://apikl.ai";
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    private HttpHeaders buildHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        String apiKey = settings.getApiKey();
        if (apiKey != null && !apiKey.isEmpty()) {
            headers.setBearerAuth(apiKey);
        }

        return headers;
    }

    private ResponseEntity<String> doPost(String url, ObjectNode body) throws Exception {
        HttpHeaders headers = buildHeaders();
        HttpEntity<String> entity = new HttpEntity<>(mapper.writeValueAsString(body), headers);
        return restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
    }

    private ResponseEntity<String> doPostMultipart(String url, MultiValueMap<String, Object> parts) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        String apiKey = settings.getApiKey();
        if (apiKey != null && !apiKey.isEmpty()) {
            headers.setBearerAuth(apiKey);
        }
        HttpEntity<MultiValueMap<String, Object>> entity = new HttpEntity<>(parts, headers);
        return restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
    }

    /**
     * Get default size based on model name.
     * - 4k models default to 3840x2160
     * - gpt-image-2.5 (upscale) and other gpt-image-2.5 models default to 2048x2048
     */
    private String getDefaultSize(String model) {
        if (model == null) {
            return DEFAULT_SIZE_2K;
        }
        if (model.endsWith("-4k") || model.contains("-4k-")) {
            return DEFAULT_SIZE_4K;
        }
        return DEFAULT_SIZE_2K;
    }

    /** ByteArrayResource 子类：让 multipart 上传带上文件名（否则 part 不带 filename）。 */
    private static final class UploadImageResource extends ByteArrayResource {
        private final String filename;

        private UploadImageResource(byte[] byteArray, String filename) {
            super(byteArray);
            this.filename = filename;
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }

    /** 参考图解析结果：字节、文件名与 Content-Type。 */
    private static final class ResolvedImage {
        private final byte[] bytes;
        private final String filename;
        private final MediaType mediaType;

        private ResolvedImage(byte[] bytes, String filename, MediaType mediaType) {
            this.bytes = bytes;
            this.filename = filename;
            this.mediaType = mediaType;
        }
    }
}
