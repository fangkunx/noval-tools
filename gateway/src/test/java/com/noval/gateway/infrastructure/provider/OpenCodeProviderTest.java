package com.noval.gateway.infrastructure.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.domain.model.ChatCommand;
import com.noval.gateway.domain.model.ChatResult;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.model.ProviderType;
import com.noval.gateway.domain.spi.GatewayProvider;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.logging.ProviderRequestLogger;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for OpenCodeProvider model-id parsing, prompt mapping, capability limits and chat responses.
 */
class OpenCodeProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void resolveBareModelId_acceptsPrefixVariantsAndBareId() {
        // 前缀解析由 GatewayProvider 默认方法统一提供，这里只构造 Provider 实例
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setBaseUrl("http://127.0.0.1:1");
        OpenCodeProvider provider = new OpenCodeProvider(
                settings, new ProviderRequestLogger(MAPPER, false, false), MAPPER);

        assertEquals("deepseek-v4.1-flash-free", provider.resolveBareModelId("OPENCODE/deepseek-v4.1-flash-free"));
        assertEquals("deepseek-v4.1-flash-free", provider.resolveBareModelId("opencode/deepseek-v4.1-flash-free"));
        assertEquals("deepseek-v4.1-flash-free", provider.resolveBareModelId("OpenCode/deepseek-v4.1-flash-free"));
        assertEquals("deepseek-v4.1-flash-free", provider.resolveBareModelId("OPENCODE:deepseek-v4.1-flash-free"));
        assertEquals("deepseek-v4.1-flash-free", provider.resolveBareModelId("deepseek-v4.1-flash-free"));

        assertNull(provider.resolveBareModelId("OPENAI/deepseek-v4.1-flash-free"));
        assertNull(provider.resolveBareModelId("ARK/deepseek-v4.1-flash"));
        assertNull(provider.resolveBareModelId("OPENCODE/"));
        assertNull(provider.resolveBareModelId(""));
        assertNull(provider.resolveBareModelId(null));
    }

    @Test
    void supportsModel_acceptsThreeFormsForFallbackCatalog() throws Exception {
        server = startServer(exchange -> respond(exchange, 200, "{\"location\":{},\"data\":[]}"));
        OpenCodeProvider provider = provider(server);

        assertTrue(provider.getSupportedModels().size() >= 9);
        ModelSpec sample = provider.getSupportedModels().stream()
                .filter(m -> m.getId().equals("OPENCODE/deepseek-v4.1-flash-free"))
                .findFirst().orElse(null);
        assertNotNull(sample);
        assertEquals(ProviderType.OPENCODE, sample.getProviderType());
        assertEquals(Collections.singleton(com.noval.gateway.domain.model.Capability.CHAT), sample.getCapabilities());

        assertTrue(provider.supportsModel("OPENCODE/deepseek-v4.1-flash-free"));
        assertTrue(provider.supportsModel("opencode/deepseek-v4.1-flash-free"));
        assertTrue(provider.supportsModel("deepseek-v4.1-flash-free"));
        assertTrue(provider.supportsModel("OPENCODE/big-pickle"));

        assertFalse(provider.supportsModel("OPENCODE/unknown-free"));
        assertFalse(provider.supportsModel("OPENAI/deepseek-v4.1-flash-free"));
        assertFalse(provider.supportsModel("ARK/deepseek-v4.1-flash-free"));
        assertFalse(provider.supportsModel("OPENCODE/"));
        assertFalse(provider.supportsModel(""));
        assertFalse(provider.supportsModel(null));
    }

    @Test
    void buildPrompt_singleUserTextIsRaw() {
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(
                        ChatCommand.Message.ofText("user", "你好，请介绍一下自己。")))
                .build();

        assertEquals("你好，请介绍一下自己。", OpenCodeProvider.buildPrompt(command));
    }

    @Test
    void buildPrompt_multipleTextPartsJoinedByNewline() {
        ChatCommand.Message user = new ChatCommand.Message("user", Arrays.asList(
                ChatCommand.ContentPart.text("第一段"),
                ChatCommand.ContentPart.text("第二段")));
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(user))
                .build();

        assertEquals("第一段\n第二段", OpenCodeProvider.buildPrompt(command));
    }

    @Test
    void buildPrompt_roleLabelledBlocksForMultiMessage() {
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Arrays.asList(
                        ChatCommand.Message.ofText("system", "你是助手"),
                        ChatCommand.Message.ofText("user", "你好"),
                        ChatCommand.Message.ofText("assistant", "你好，有什么可以帮你？"),
                        ChatCommand.Message.ofText("user", "继续")))
                .build();

        assertEquals("[system]\n你是助手\n\n[user]\n你好\n\n[assistant]\n你好，有什么可以帮你？\n\n[user]\n继续",
                OpenCodeProvider.buildPrompt(command));
    }

    @Test
    void buildPrompt_singleSystemMessageStillUsesRoleLabel() {
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(ChatCommand.Message.ofText("system", "仅系统")))
                .build();

        assertEquals("[system]\n仅系统", OpenCodeProvider.buildPrompt(command));
    }

    @Test
    void containsImage_detectsImageContentPart() {
        ChatCommand textOnly = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(ChatCommand.Message.ofText("user", "hi")))
                .build();
        assertFalse(OpenCodeProvider.containsImage(textOnly));

        ChatCommand.Message withImage = new ChatCommand.Message("user", Arrays.asList(
                ChatCommand.ContentPart.text("看图"),
                ChatCommand.ContentPart.imageUrl("https://example.com/a.png")));
        ChatCommand imageCommand = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(withImage))
                .build();
        assertTrue(OpenCodeProvider.containsImage(imageCommand));
    }

    @Test
    void chat_imageRequestRejectedWithoutCallingUpstream() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server = startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 200, "{\"data\":{\"text\":\"unexpected\"}}");
        });
        OpenCodeProvider provider = provider(server);

        ChatCommand.Message withImage = new ChatCommand.Message("user", Arrays.asList(
                ChatCommand.ContentPart.text("描述图片"),
                ChatCommand.ContentPart.imageUrl("https://example.com/a.png")));
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .messages(Collections.singletonList(withImage))
                .build();

        ChatResult result = provider.chat(command, "OPENCODE/deepseek-v4.1-flash-free");

        assertFalse(result.isSuccess());
        assertEquals("OpenCode provider does not support image content (CHAT only)", result.getError());
        assertEquals(0, calls.get());
    }

    @Test
    void chat_successMapsResponseAndSendsBareModelId() throws Exception {
        AtomicReference<String> createBody = new AtomicReference<>();
        AtomicReference<String> promptBody = new AtomicReference<>();
        server = startSessionStub(createBody, promptBody, "pong");
        OpenCodeProvider provider = provider(server);
        ChatCommand command = ChatCommand.builder()
                .model("opencode/deepseek-v4.1-flash-free")
                .temperature(0.2)
                .maxTokens(32)
                .messages(Collections.singletonList(ChatCommand.Message.ofText("user", "ping")))
                .build();

        ChatResult result = provider.chat(command, "opencode/deepseek-v4.1-flash-free");

        assertTrue(result.isSuccess(), result.getError());
        assertNotNull(result.getId());
        assertTrue(result.getId().startsWith("opencode-"));
        assertEquals("pong", result.getContent());
        assertEquals("stop", result.getFinishReason());
        assertNull(result.getUsage());

        JsonNode createJson = MAPPER.readTree(createBody.get());
        assertEquals("opencode", createJson.path("model").path("providerID").asText());
        assertEquals("deepseek-v4.1-flash-free", createJson.path("model").path("id").asText());
        assertFalse(createJson.has("temperature"));
        assertFalse(createJson.has("max_tokens"));
        assertEquals("ping", MAPPER.readTree(promptBody.get()).path("text").asText());
    }

    @Test
    void chatStream_successEmitsSinglePseudoChunk() throws Exception {
        server = startSessionStub(null, null, "完整回答");
        OpenCodeProvider provider = provider(server);
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .stream(true)
                .messages(Collections.singletonList(ChatCommand.Message.ofText("user", "hi")))
                .build();

        List<GatewayProvider.ChatStreamChunk> chunks = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();
        provider.chatStream(command, "OPENCODE/deepseek-v4.1-flash-free", chunks::add, errors::add);

        assertTrue(errors.isEmpty());
        assertEquals(1, chunks.size());
        assertEquals("完整回答", chunks.get(0).getContent());
        assertEquals("stop", chunks.get(0).getFinishReason());
        assertNull(chunks.get(0).getUsage());
        assertTrue(chunks.get(0).getId().startsWith("opencode-"));
    }

    @Test
    void chatStream_errorUsesOnErrorWithoutChunk() throws Exception {
        server = startServer(exchange -> respond(exchange, 502,
                "{\"_tag\":\"ProviderRequestError\",\"reason\":\"rate_limit\",\"status\":429,"
                        + "\"message\":\"Free usage limit reached.\",\"retryAfterMs\":1000}"));
        OpenCodeProvider provider = provider(server);
        ChatCommand command = ChatCommand.builder()
                .model("OPENCODE/deepseek-v4.1-flash-free")
                .stream(true)
                .messages(Collections.singletonList(ChatCommand.Message.ofText("user", "hi")))
                .build();

        List<GatewayProvider.ChatStreamChunk> chunks = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();
        provider.chatStream(command, "OPENCODE/deepseek-v4.1-flash-free", chunks::add, errors::add);

        assertTrue(chunks.isEmpty());
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).getMessage().contains("reason=rate_limit"));
        assertTrue(errors.get(0).getMessage().contains("retryAfterMs=1000"));
    }

    private OpenCodeProvider provider(HttpServer httpServer) {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setBaseUrl("http://127.0.0.1:" + httpServer.getAddress().getPort());
        settings.setPassword("password");
        settings.setConnectTimeoutMs(1000L);
        settings.setReadTimeoutMs(5000L);
        settings.setModelRefreshMs(300000L);
        ProviderRequestLogger logger = new ProviderRequestLogger(MAPPER, false, false);
        return new OpenCodeProvider(settings, logger, MAPPER);
    }

    private HttpServer startSessionStub(AtomicReference<String> createBody,
                                        AtomicReference<String> promptBody,
                                        String assistantText) throws IOException {
        String sessionId = "ses_test123";
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", exchange -> {
            String key = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            if ("POST /api/session".equals(key)) {
                if (createBody != null) {
                    createBody.set(readBody(exchange));
                }
                respond(exchange, 200, "{\"data\":{\"id\":\"" + sessionId + "\"}}");
            } else if (("POST /api/session/" + sessionId + "/prompt").equals(key)) {
                if (promptBody != null) {
                    promptBody.set(readBody(exchange));
                }
                respond(exchange, 200, "{\"data\":{\"type\":\"user\"}}");
            } else if (("POST /api/experimental/session/" + sessionId + "/wait").equals(key)
                    || ("DELETE /api/session/" + sessionId).equals(key)) {
                respond(exchange, 204, "");
            } else if (("GET /api/session/" + sessionId + "/message").equals(key)) {
                String escaped = assistantText.replace("\\", "\\\\").replace("\"", "\\\"");
                respond(exchange, 200, "{\"data\":[{\"type\":\"assistant\",\"finish\":\"stop\","
                        + "\"time\":{\"created\":2},\"content\":[{\"type\":\"text\",\"text\":\"" + escaped + "\"}]}]}");
            } else {
                respond(exchange, 200, "{\"location\":{},\"data\":[]}");
            }
        });
        httpServer.start();
        return httpServer;
    }

    private HttpServer startServer(HttpHandler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", handler);
        httpServer.start();
        return httpServer;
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
}
