package com.noval.gateway.infrastructure.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelInfo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP contract tests for OpenCodeClient using a local JDK HttpServer stub.
 */
class OpenCodeClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PASSWORD = "testpass123";
    private static final String EXPECTED_AUTH = "Basic " + Base64.getEncoder()
            .encodeToString(("opencode:" + PASSWORD).getBytes(StandardCharsets.UTF_8));
    private static final String SESSION_ID = "ses_test123";
    private static final String ASSISTANT_MESSAGE = "{\"data\":["
            + "{\"type\":\"idle\",\"outcome\":\"succeeded\",\"time\":{\"created\":3}},"
            + "{\"type\":\"assistant\",\"finish\":\"stop\",\"time\":{\"created\":2},"
            + "\"content\":[{\"type\":\"reasoning\",\"text\":\"thinking\"},{\"type\":\"text\",\"text\":\"你好，世界\"}]},"
            + "{\"type\":\"user\",\"text\":\"请回复：你好\",\"time\":{\"created\":1}}]}";

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void generateText_usesSessionFlowWithBasicAuthAndExpectedBodies() throws Exception {
        List<String> calls = new ArrayList<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedCreateBody = new AtomicReference<>();
        AtomicReference<String> capturedPromptBody = new AtomicReference<>();

        startSessionServer(new SessionFlow()
                .onCreate(exchange -> {
                    capturedCreateBody.set(readBody(exchange));
                    respond(exchange, 200, "{\"data\":{\"id\":\"" + SESSION_ID + "\"}}");
                })
                .onPrompt(exchange -> {
                    capturedPromptBody.set(readBody(exchange));
                    respond(exchange, 200, "{\"data\":{\"type\":\"user\"}}");
                })
                .onMessage(exchange -> respond(exchange, 200, ASSISTANT_MESSAGE))
                .captureAuth(capturedAuth)
                .record(calls));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        String text = client.generateText("deepseek-v4.1-flash-free", "请回复：你好");

        assertEquals("你好，世界", text);
        assertEquals(EXPECTED_AUTH, capturedAuth.get());
        assertEquals("POST /api/session", calls.get(0));
        assertEquals("POST /api/session/" + SESSION_ID + "/prompt", calls.get(1));
        assertEquals("POST /api/experimental/session/" + SESSION_ID + "/wait", calls.get(2));
        assertEquals("GET /api/session/" + SESSION_ID + "/message", calls.get(3));
        assertEquals("DELETE /api/session/" + SESSION_ID, calls.get(4));

        JsonNode createBody = MAPPER.readTree(capturedCreateBody.get());
        assertEquals("opencode", createBody.path("model").path("providerID").asText());
        assertEquals("deepseek-v4.1-flash-free", createBody.path("model").path("id").asText());

        JsonNode promptBody = MAPPER.readTree(capturedPromptBody.get());
        assertEquals("请回复：你好", promptBody.path("text").asText());
        assertTrue(promptBody.path("metadata").isMissingNode());
    }

    @Test
    void generateText_includesMetadataVariantWhenConfigured() throws Exception {
        AtomicReference<String> capturedPromptBody = new AtomicReference<>();

        startSessionServer(new SessionFlow()
                .onPrompt(exchange -> {
                    capturedPromptBody.set(readBody(exchange));
                    respond(exchange, 200, "{\"data\":{\"type\":\"user\"}}");
                })
                .onMessage(exchange -> respond(exchange, 200, ASSISTANT_MESSAGE)));

        ProviderConfig.ProviderSettings settings = settings(serverBaseUrl());
        settings.setVariant("max");
        OpenCodeClient client = new OpenCodeClient(settings, MAPPER);

        assertEquals("你好，世界", client.generateText("deepseek-v4.1-flash-free", "请回复：你好"));

        JsonNode promptBody = MAPPER.readTree(capturedPromptBody.get());
        JsonNode modelMeta = promptBody.path("metadata").path("model");
        assertEquals("deepseek-v4.1-flash-free", modelMeta.path("modelID").asText());
        assertEquals("opencode", modelMeta.path("providerID").asText());
        assertEquals("max", modelMeta.path("variant").asText());
    }

    @Test
    void generateText_wait404_fallsBackToPollingMessages() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 200, "{\"data\":{\"id\":\"" + SESSION_ID + "\"}}"))
                .onWait(exchange -> respond(exchange, 404, "{\"_tag\":\"NotFoundError\"}"))
                .onMessage(exchange -> respond(exchange, 200, ASSISTANT_MESSAGE)));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        assertEquals("你好，世界", client.generateText("big-pickle", "hi"));
    }

    @Test
    void generateText_structuredSessionError_passesThroughRateLimitDetails() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 200, "{\"data\":{\"id\":\"" + SESSION_ID + "\"}}"))
                .onMessage(exchange -> respond(exchange, 200,
                        "{\"data\":[{\"type\":\"assistant\",\"finish\":\"error\",\"time\":{\"created\":2},"
                                + "\"content\":[],\"error\":{\"type\":\"ProviderRequestError\","
                                + "\"message\":\"Free usage limit reached.\",\"status\":429,\"retryAfterMs\":4214000}}]}")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertEquals(429, e.getHttpStatus());
            assertEquals("ProviderRequestError", e.getTag());
            assertEquals(Long.valueOf(4214000L), e.getRetryAfterMs());
            assertTrue(e.getMessage().contains("Free usage limit reached."), "actual: " + e.getMessage());
            assertTrue(e.getMessage().contains("retryAfterMs=4214000"), "actual: " + e.getMessage());
        }
    }

    @Test
    void fetchModels_sendsBasicAuthAndParsesList() throws Exception {
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedMethod = new AtomicReference<>();

        server = startServer(exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedMethod.set(exchange.getRequestMethod());
            respond(exchange, 200, "{\"location\":{\"directory\":\"C:\\\\work\"},\"data\":[{"
                    + "\"id\":\"deepseek-v4.1-flash-free\",\"providerID\":\"opencode\",\"type\":\"chat\","
                    + "\"enabled\":true,\"name\":\"DeepSeek Free\",\"status\":\"active\","
                    + "\"cost\":[{\"input\":0,\"output\":0,\"cache\":{\"read\":0,\"write\":0}}]}]}");
        });

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        List<OpenCodeModelInfo> models = client.fetchModels();

        assertEquals("GET", capturedMethod.get());
        assertEquals(EXPECTED_AUTH, capturedAuth.get());
        assertEquals(1, models.size());
        assertEquals("deepseek-v4.1-flash-free", models.get(0).getId());
        assertEquals("DeepSeek Free", models.get(0).getName());
    }

    @Test
    void generateText_http401_mapsToAuthenticationError() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> {
                    exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"Secure Area\"");
                    respond(exchange, 401,
                            "{\"_tag\":\"UnauthorizedError\",\"message\":\"Authentication required\"}");
                }));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertEquals(401, e.getHttpStatus());
            assertTrue(e.getMessage().contains("OpenCode authentication failed"), "actual: " + e.getMessage());
            assertTrue(e.getMessage().contains("Authentication required"), "actual: " + e.getMessage());
        }
    }

    @Test
    void generateText_http502_passesThroughRateLimitDetails() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 502,
                        "{\"_tag\":\"ProviderRequestError\",\"providerID\":\"opencode\",\"reason\":\"rate_limit\","
                                + "\"message\":\"Free usage limit reached.\",\"status\":429,\"retryAfterMs\":4214000}")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertEquals(502, e.getHttpStatus());
            assertEquals("ProviderRequestError", e.getTag());
            assertEquals("rate_limit", e.getReason());
            assertEquals(429, e.getUpstreamStatus());
            assertEquals(Long.valueOf(4214000L), e.getRetryAfterMs());
            assertTrue(e.getMessage().contains("ProviderRequestError"));
            assertTrue(e.getMessage().contains("status=429"));
            assertTrue(e.getMessage().contains("reason=rate_limit"));
            assertTrue(e.getMessage().contains("Free usage limit reached."));
            assertTrue(e.getMessage().contains("retryAfterMs=4214000"));
        }
    }

    @Test
    void generateText_modelNotFound_passesThroughUpstreamMessage() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 404,
                        "{\"_tag\":\"ModelNotFoundError\",\"providerID\":\"opencode\","
                                + "\"modelID\":\"missing\",\"message\":\"Model not found: opencode/missing\"}")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("missing", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertEquals(404, e.getHttpStatus());
            assertEquals("ModelNotFoundError", e.getTag());
            assertEquals("Model not found: opencode/missing", e.getMessage());
        }
    }

    @Test
    void generateText_nonJsonError_fallsBackToRawBody() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 500, "upstream exploded")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertEquals(500, e.getHttpStatus());
            assertEquals("upstream exploded", e.getMessage());
        }
    }

    @Test
    void generateText_missingSessionId_isInvalidResponse() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 200, "{\"data\":{}}")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertNotNull(e.getMessage());
            assertTrue(e.getMessage().contains("missing data.id"));
        }
    }

    @Test
    void generateText_emptyAssistantText_isInvalidResponse() throws Exception {
        startSessionServer(new SessionFlow()
                .onCreate(exchange -> respond(exchange, 200, "{\"data\":{\"id\":\"" + SESSION_ID + "\"}}"))
                .onMessage(exchange -> respond(exchange, 200,
                        "{\"data\":[{\"type\":\"assistant\",\"finish\":\"stop\",\"time\":{\"created\":2},\"content\":[]}]}")));

        OpenCodeClient client = new OpenCodeClient(settings(serverBaseUrl()), MAPPER);
        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertNotNull(e.getMessage());
            assertTrue(e.getMessage().contains("empty assistant text"));
        }
    }

    @Test
    void generateText_serverDown_reportsUnavailable() throws Exception {
        HttpServer closedServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = closedServer.getAddress().getPort();
        closedServer.stop(0);

        ProviderConfig.ProviderSettings settings = settings("http://127.0.0.1:" + port);
        settings.setConnectTimeoutMs(500L);
        OpenCodeClient client = new OpenCodeClient(settings, MAPPER);

        try {
            client.generateText("deepseek-v4.1-flash-free", "hi");
            throw new AssertionError("expected OpenCodeException");
        } catch (OpenCodeException e) {
            assertTrue(e.getMessage().startsWith("OpenCode server unavailable at http://127.0.0.1:" + port));
        }
    }

    private ProviderConfig.ProviderSettings settings(String baseUrl) {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setBaseUrl(baseUrl);
        settings.setPassword(PASSWORD);
        settings.setConnectTimeoutMs(2000L);
        settings.setReadTimeoutMs(5000L);
        return settings;
    }

    private HttpServer startServer(HttpHandler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", handler);
        httpServer.start();
        return httpServer;
    }

    private void startSessionServer(SessionFlow flow) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (flow.authCapture != null) {
                flow.authCapture.set(exchange.getRequestHeaders().getFirst("Authorization"));
            }
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if (flow.calls != null) {
                flow.calls.add(method + " " + path);
            }
            HttpHandler handler = null;
            if ("POST /api/session".equals(method + " " + path)) {
                handler = flow.onCreate;
            } else if (("POST /api/session/" + SESSION_ID + "/prompt").equals(method + " " + path)) {
                handler = flow.onPrompt;
            } else if (("POST /api/experimental/session/" + SESSION_ID + "/wait").equals(method + " " + path)) {
                handler = flow.onWait;
            } else if (("GET /api/session/" + SESSION_ID + "/message").equals(method + " " + path)) {
                handler = flow.onMessage;
            } else if (("DELETE /api/session/" + SESSION_ID).equals(method + " " + path)) {
                handler = flow.onDelete;
            }
            if (handler != null) {
                handler.handle(exchange);
            } else {
                respond(exchange, 404, "{\"_tag\":\"NotFoundError\"}");
            }
        });
        server.start();
    }

    private String serverBaseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static class SessionFlow {
        private List<String> calls;
        private AtomicReference<String> authCapture;
        private HttpHandler onCreate = exchange -> respond(exchange, 200,
                "{\"data\":{\"id\":\"" + SESSION_ID + "\"}}");
        private HttpHandler onPrompt = exchange -> respond(exchange, 200, "{\"data\":{\"type\":\"user\"}}");
        private HttpHandler onWait = exchange -> respond(exchange, 204, "");
        private HttpHandler onMessage = exchange -> respond(exchange, 200, ASSISTANT_MESSAGE);
        private HttpHandler onDelete = exchange -> respond(exchange, 204, "");

        SessionFlow record(List<String> calls) {
            this.calls = calls;
            return this;
        }

        SessionFlow captureAuth(AtomicReference<String> authCapture) {
            this.authCapture = authCapture;
            return this;
        }

        SessionFlow onCreate(HttpHandler handler) {
            this.onCreate = handler;
            return this;
        }

        SessionFlow onPrompt(HttpHandler handler) {
            this.onPrompt = handler;
            return this;
        }

        SessionFlow onWait(HttpHandler handler) {
            this.onWait = handler;
            return this;
        }

        SessionFlow onMessage(HttpHandler handler) {
            this.onMessage = handler;
            return this;
        }
    }
}
