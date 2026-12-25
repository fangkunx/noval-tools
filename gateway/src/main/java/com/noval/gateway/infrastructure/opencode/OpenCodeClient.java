package com.noval.gateway.infrastructure.opencode;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeError;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelInfo;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelListResponse;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelRef;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodePromptRequest;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeSessionCreateRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * HTTP client for the local OpenCode v2.4.2 server (`opencode serve`).
 *
 * Endpoints used:
 * - POST /api/session                         : create an isolated chat session for the model
 * - POST /api/session/{id}/prompt             : enqueue the user prompt and start the agent
 * - POST /api/experimental/session/{id}/wait  : wait for the session agent to become idle
 * - GET  /api/session/{id}/message            : read the assistant text / structured error
 * - DELETE /api/session/{id}                  : clean up the temporary session
 * - GET  /api/model                           : model list for free-model discovery
 *
 * Note: POST /api/experimental/generate/text uses the server's base configuration and hits
 * the free "gateway" upstream quota; session-based generation follows the same path as the
 * local web UI and is not subject to that quota.
 *
 * Authentication: HTTP Basic, username "opencode", password from config / OPENCODE_PASSWORD.
 */
public class OpenCodeClient {

    private static final Logger log = LoggerFactory.getLogger(OpenCodeClient.class);

    private static final String API_PROVIDER_ID = "opencode";
    private static final String AUTH_USERNAME = "opencode";
    private static final String DEFAULT_BASE_URL = "http://127.0.0.1:4444";
    private static final String MODEL_PATH = "/api/model";
    private static final String SESSION_PATH = "/api/session";
    private static final String SESSION_WAIT_PREFIX = "/api/experimental/session/";
    private static final String PROMPT_SUFFIX = "/prompt";
    private static final String WAIT_SUFFIX = "/wait";
    private static final String MESSAGE_SUFFIX = "/message";
    private static final long POLL_INTERVAL_MS = 500L;

    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 5000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 300000;

    private final ProviderConfig.ProviderSettings settings;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public OpenCodeClient(ProviderConfig.ProviderSettings settings, ObjectMapper mapper) {
        this.settings = settings != null ? settings : new ProviderConfig.ProviderSettings();
        this.mapper = mapper != null ? mapper : new ObjectMapper();
        this.baseUrl = normalizeBaseUrl(this.settings.getBaseUrl());
        this.connectTimeoutMs = toInt(this.settings.getConnectTimeoutMs(), DEFAULT_CONNECT_TIMEOUT_MS);
        this.readTimeoutMs = toInt(this.settings.getReadTimeoutMs(), DEFAULT_READ_TIMEOUT_MS);
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * One-shot generation via an isolated OpenCode session (same execution path as the web UI).
     */
    public String generateText(String bareModelId, String prompt) throws OpenCodeException {
        OpenCodeModelRef modelRef = new OpenCodeModelRef(API_PROVIDER_ID, bareModelId);
        String sessionId = null;
        try {
            String createdRaw = execute("POST", SESSION_PATH,
                    new OpenCodeSessionCreateRequest("gateway", modelRef));
            sessionId = parseSessionId(createdRaw);
            String sessionPath = SESSION_PATH + "/" + sessionId;

            execute("POST", sessionPath + PROMPT_SUFFIX,
                    new OpenCodePromptRequest(prompt, modelRef, settings.getVariant()));
            waitForSession(sessionId);
            return readAssistantText(sessionPath);
        } finally {
            if (sessionId != null) {
                try {
                    execute("DELETE", SESSION_PATH + "/" + sessionId, null);
                } catch (Exception e) {
                    log.debug("Failed to clean up OpenCode session {}: {}", sessionId, e.getMessage());
                }
            }
        }
    }

    /**
     * Fetch all chat models from GET /api/model.
     */
    public List<OpenCodeModelInfo> fetchModels() throws OpenCodeException {
        String raw = execute("GET", MODEL_PATH, null);
        if (isBlank(raw)) {
            return Collections.emptyList();
        }

        OpenCodeModelListResponse response;
        try {
            response = mapper.readValue(raw, OpenCodeModelListResponse.class);
        } catch (Exception e) {
            throw new OpenCodeException("Invalid OpenCode model response: " + e.getMessage(), e);
        }

        if (response == null || response.getData() == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(response.getData()));
    }

    private String parseSessionId(String raw) throws OpenCodeException {
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (Exception e) {
            throw new OpenCodeException("Invalid OpenCode session response: " + e.getMessage(), e);
        }
        String id = root != null ? root.path("data").path("id").asText(null) : null;
        if (isBlank(id)) {
            throw new OpenCodeException("Invalid OpenCode session response: missing data.id");
        }
        return id;
    }

    private void waitForSession(String sessionId) throws OpenCodeException {
        try {
            execute("POST", SESSION_WAIT_PREFIX + sessionId + WAIT_SUFFIX, null);
        } catch (OpenCodeException e) {
            // Older server versions may not have the experimental wait endpoint;
            // readAssistantText() falls back to polling the message list.
            if (e.getHttpStatus() == null || e.getHttpStatus() != 404) {
                throw e;
            }
            log.debug("OpenCode session wait endpoint not available; falling back to polling");
        }
    }

    private String readAssistantText(String sessionPath) throws OpenCodeException {
        long deadline = System.currentTimeMillis() + readTimeoutMs;
        while (true) {
            String raw = execute("GET", sessionPath + MESSAGE_SUFFIX, null);
            JsonNode messages = parseMessages(raw);
            JsonNode assistant = latestFinishedAssistant(messages);
            if (assistant != null) {
                JsonNode error = assistant.path("error");
                if (!error.isMissingNode() && !error.isNull()) {
                    throw buildSessionError(error);
                }
                if ("error".equals(assistant.path("finish").asText())) {
                    throw new OpenCodeException("OpenCode assistant generation failed");
                }
                String text = extractText(assistant.path("content"));
                if (isBlank(text)) {
                    throw new OpenCodeException("Invalid OpenCode response: empty assistant text");
                }
                return text;
            }
            JsonNode idle = latestIdle(messages);
            if (idle != null) {
                JsonNode error = idle.path("error");
                if (!error.isMissingNode() && !error.isNull()) {
                    throw buildSessionError(error);
                }
                if ("failed".equals(idle.path("outcome").asText())) {
                    throw new OpenCodeException("OpenCode session failed");
                }
            }
            if (System.currentTimeMillis() >= deadline) {
                throw new OpenCodeException("OpenCode generation timed out after " + readTimeoutMs + "ms");
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new OpenCodeException("OpenCode generation interrupted", e);
            }
        }
    }

    private JsonNode parseMessages(String raw) throws OpenCodeException {
        JsonNode root;
        try {
            root = isBlank(raw) ? null : mapper.readTree(raw);
        } catch (Exception e) {
            throw new OpenCodeException("Invalid OpenCode message response: " + e.getMessage(), e);
        }
        JsonNode data = root != null ? root.path("data") : null;
        return data != null && data.isArray() ? data : mapper.createArrayNode();
    }

    private static JsonNode latestFinishedAssistant(JsonNode messages) {
        JsonNode latest = null;
        long latestCreated = -1L;
        for (JsonNode message : messages) {
            if (!"assistant".equals(message.path("type").asText()) || !message.hasNonNull("finish")) {
                continue;
            }
            long created = message.path("time").path("created").asLong(0L);
            if (latest == null || created >= latestCreated) {
                latest = message;
                latestCreated = created;
            }
        }
        return latest;
    }

    private static JsonNode latestIdle(JsonNode messages) {
        JsonNode latest = null;
        long latestCreated = -1L;
        for (JsonNode message : messages) {
            if (!"idle".equals(message.path("type").asText())) {
                continue;
            }
            long created = message.path("time").path("created").asLong(0L);
            if (latest == null || created >= latestCreated) {
                latest = message;
                latestCreated = created;
            }
        }
        return latest;
    }

    private static String extractText(JsonNode content) {
        if (content == null || !content.isArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : content) {
            if ("text".equals(part.path("type").asText()) && part.hasNonNull("text")) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(part.path("text").asText());
            }
        }
        return sb.toString();
    }

    private OpenCodeException buildSessionError(JsonNode error) {
        String type = error.path("type").asText(null);
        String message = error.path("message").asText(null);
        Integer status = error.hasNonNull("status") ? error.path("status").asInt() : null;
        Long retryAfterMs = error.hasNonNull("retryAfterMs") ? error.path("retryAfterMs").asLong() : null;

        StringBuilder sb = new StringBuilder();
        sb.append("OpenCode error [");
        sb.append(!isBlank(type) ? type : "SessionError");
        if (status != null) {
            sb.append(", status=").append(status);
        }
        sb.append("]: ");
        sb.append(!isBlank(message) ? message : "Unknown session error");
        if (retryAfterMs != null) {
            sb.append(" (retryAfterMs=").append(retryAfterMs).append(")");
        }
        return new OpenCodeException(sb.toString(), status, type, null, null, retryAfterMs, null);
    }

    private String execute(String method, String path, Object requestBody) throws OpenCodeException {
        byte[] requestBytes = null;
        if (requestBody != null) {
            try {
                requestBytes = mapper.writeValueAsBytes(requestBody);
            } catch (JsonProcessingException e) {
                throw new OpenCodeException("Failed to serialize OpenCode request: " + e.getMessage(), e);
            }
        }

        HttpURLConnection connection = null;
        try {
            URL url = new URL(baseUrl + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(connectTimeoutMs);
            connection.setReadTimeout(readTimeoutMs);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Basic " + basicToken());

            if (requestBytes != null) {
                connection.setDoOutput(true);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(requestBytes);
                }
            }

            int status = connection.getResponseCode();
            String rawBody = "";
            if (status >= 400) {
                InputStream errorStream = connection.getErrorStream();
                if (errorStream != null) {
                    rawBody = readStream(errorStream);
                }
            } else {
                InputStream responseStream = connection.getInputStream();
                if (responseStream != null) {
                    rawBody = readStream(responseStream);
                }
            }

            if (status < 200 || status >= 300) {
                throw buildHttpError(status, rawBody);
            }
            return rawBody;
        } catch (OpenCodeException e) {
            throw e;
        } catch (IOException e) {
            throw new OpenCodeException(
                    "OpenCode server unavailable at " + baseUrl + ": " + rootCauseMessage(e), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private OpenCodeException buildHttpError(int httpStatus, String rawBody) {
        OpenCodeError error = null;
        if (!isBlank(rawBody)) {
            try {
                error = mapper.readValue(rawBody, OpenCodeError.class);
            } catch (Exception parseEx) {
                log.debug("Failed to parse OpenCode error body: {}", parseEx.getMessage());
            }
        }

        String message = formatHttpErrorMessage(httpStatus, rawBody, error);
        String tag = error != null ? error.getTag() : null;
        String reason = error != null ? error.getReason() : null;
        Integer upstreamStatus = error != null ? error.getStatus() : null;
        Long retryAfterMs = error != null ? error.getRetryAfterMs() : null;
        return new OpenCodeException(message, httpStatus, tag, reason, upstreamStatus, retryAfterMs, null);
    }

    private String formatHttpErrorMessage(int httpStatus, String rawBody, OpenCodeError error) {
        String upstreamMessage = error != null ? error.getMessage() : null;
        String tag = error != null ? error.getTag() : null;

        if (httpStatus == 401) {
            String base = "OpenCode authentication failed (check OPENCODE_PASSWORD)";
            String detail = !isBlank(upstreamMessage) ? upstreamMessage : rawBody;
            return isBlank(detail) ? base : base + ": " + detail;
        }

        if (error != null && ("ProviderRequestError".equals(tag) || !isBlank(error.getReason()))) {
            StringBuilder sb = new StringBuilder();
            sb.append("OpenCode error [");
            sb.append(!isBlank(tag) ? tag : "ProviderRequestError");
            if (error.getStatus() != null) {
                sb.append(", status=").append(error.getStatus());
            }
            if (!isBlank(error.getReason())) {
                sb.append(", reason=").append(error.getReason());
            }
            sb.append("]: ");
            sb.append(!isBlank(upstreamMessage) ? upstreamMessage : (!isBlank(rawBody) ? rawBody : "Unknown error"));
            if (error.getRetryAfterMs() != null) {
                sb.append(" (retryAfterMs=").append(error.getRetryAfterMs()).append(")");
            }
            return sb.toString();
        }

        if (!isBlank(upstreamMessage)) {
            return upstreamMessage;
        }
        if (!isBlank(tag)) {
            return isBlank(rawBody) ? "OpenCode error [" + tag + "]" : "OpenCode error [" + tag + "]: " + rawBody;
        }
        if (!isBlank(rawBody)) {
            return rawBody;
        }
        return "OpenCode HTTP " + httpStatus;
    }

    private String basicToken() {
        String password = settings.getPassword();
        if (isBlank(password)) {
            // Backward-compatible fallback: some local configs put the password in api-key.
            password = settings.getApiKey();
        }
        if (password == null) {
            password = "";
        }
        String credentials = AUTH_USERNAME + ":" + password;
        return Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private static String readStream(InputStream stream) throws IOException {
        try (InputStream in = stream;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String normalizeBaseUrl(String url) {
        if (isBlank(url)) {
            return DEFAULT_BASE_URL;
        }
        String value = url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value.isEmpty() ? DEFAULT_BASE_URL : value;
    }

    private static int toInt(Long value, int defaultValue) {
        if (value == null || value <= 0) {
            return defaultValue;
        }
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : value.intValue();
    }

    private static String rootCauseMessage(Throwable throwable) {
        Throwable current = throwable;
        Throwable deepest = throwable;
        while (current != null && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
            deepest = current;
        }
        if (deepest != null && !isBlank(deepest.getMessage())) {
            return deepest.getMessage();
        }
        return throwable != null && !isBlank(throwable.getMessage()) ? throwable.getMessage() : "unknown error";
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
