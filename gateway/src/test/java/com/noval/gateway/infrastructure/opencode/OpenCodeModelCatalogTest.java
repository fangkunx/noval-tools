package com.noval.gateway.infrastructure.opencode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.model.ProviderType;
import com.noval.gateway.infrastructure.config.ProviderConfig;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeCost;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelInfo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for OpenCodeModelCatalog filtering, fallback and empty-list protection.
 */
class OpenCodeModelCatalogTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void filterFreeModels_keepsOnlyFreeEnabledOpenCodeChatModels() {
        OpenCodeModelInfo bigPickle = model("big-pickle", "Big Pickle", "opencode", "chat", true, "active",
                zeroCost());
        OpenCodeModelInfo freeNoCost = model("muse-ember-1.1-free", "Muse", "opencode", "chat", true, "active",
                null);
        OpenCodeModelInfo nonFree = model("paid-model", "Paid", "opencode", "chat", true, "active",
                Collections.singletonList(cost("1", "0", "0", "0")));
        OpenCodeModelInfo nonFreeOutput = model("paid-output", "Paid2", "opencode", "chat", true, "active",
                Collections.singletonList(cost("0", "0.1", "0", "0")));
        OpenCodeModelInfo nonFreeCache = model("paid-cache", "Paid3", "opencode", "chat", true, "active",
                Collections.singletonList(cost("0", "0", "1", "0")));
        OpenCodeModelInfo otherProvider = model("other-model-free", "Other", "other", "chat", true, "active",
                zeroCost());
        OpenCodeModelInfo nonChat = model("embed-free", "Embed", "opencode", "embedding", true, "active",
                zeroCost());
        OpenCodeModelInfo disabled = model("disabled-free", "Disabled", "opencode", "chat", false, "active",
                zeroCost());
        OpenCodeModelInfo nullEnabled = model("null-enabled-free", "Null", "opencode", "chat", null, "active",
                zeroCost());
        OpenCodeModelInfo deprecated = model("deprecated-free", "Old", "opencode", "chat", true, "deprecated",
                zeroCost());
        OpenCodeModelInfo noCostNotFree = model("no-cost-paid", "NoCost", "opencode", "chat", true, "active",
                null);
        OpenCodeModelInfo nullName = model("null-name-free", null, "opencode", "chat", true, "active", null);

        List<ModelSpec> result = OpenCodeModelCatalog.filterFreeModels(Arrays.asList(
                bigPickle, freeNoCost, nonFree, nonFreeOutput, nonFreeCache, otherProvider,
                nonChat, disabled, nullEnabled, deprecated, noCostNotFree, nullName, null));

        assertEquals(3, result.size());
        assertEquals("OPENCODE/big-pickle", result.get(0).getId());
        assertEquals("Big Pickle", result.get(0).getName());
        assertEquals(ProviderType.OPENCODE, result.get(0).getProviderType());
        assertEquals(Collections.singleton(Capability.CHAT), result.get(0).getCapabilities());
        assertEquals("OPENCODE/muse-ember-1.1-free", result.get(1).getId());
        assertEquals("OPENCODE/null-name-free", result.get(2).getId());
        assertEquals("null-name-free", result.get(2).getName());
    }

    @Test
    void emptyModelList_doesNotOverwriteFallback() throws Exception {
        server = startServer(exchange -> respond(exchange, 200, "{\"location\":{},\"data\":[]}"));
        OpenCodeModelCatalog catalog = catalog(300000L);

        List<ModelSpec> models = catalog.getSupportedModels();

        assertEquals(9, models.size());
        assertTrue(catalog.containsModel("big-pickle"));
        assertTrue(catalog.containsModel("deepseek-v4.1-flash-free"));
    }

    @Test
    void successfulRefresh_replacesSnapshot_andEmptyResultKeepsExisting() throws Exception {
        AtomicReference<String> responseBody = new AtomicReference<>(modelListJson(
                "{\"id\":\"custom-free\",\"providerID\":\"opencode\",\"type\":\"chat\",\"enabled\":true,"
                        + "\"name\":\"Custom Free\",\"status\":\"active\","
                        + "\"cost\":[{\"input\":0,\"output\":0,\"cache\":{\"read\":0,\"write\":0}}]}"));
        server = startServer(exchange -> respond(exchange, 200, responseBody.get()));
        OpenCodeModelCatalog catalog = catalog(1L);

        List<ModelSpec> first = catalog.getSupportedModels();
        assertEquals(1, first.size());
        assertEquals("OPENCODE/custom-free", first.get(0).getId());

        responseBody.set("{\"location\":{},\"data\":[]}");
        Thread.sleep(10L);
        List<ModelSpec> second = catalog.getSupportedModels();

        assertEquals(1, second.size());
        assertEquals("OPENCODE/custom-free", second.get(0).getId());
    }

    @Test
    void refreshFailure_keepsFallbackSnapshot() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server = startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 500, "{}");
        });
        OpenCodeModelCatalog catalog = catalog(1L);

        List<ModelSpec> models = catalog.getSupportedModels();
        assertEquals(9, models.size());
        assertEquals(1, calls.get());
    }

    private OpenCodeModelCatalog catalog(long refreshMs) {
        ProviderConfig.ProviderSettings settings = new ProviderConfig.ProviderSettings();
        settings.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        settings.setPassword("pw");
        settings.setConnectTimeoutMs(1000L);
        settings.setReadTimeoutMs(3000L);
        OpenCodeClient client = new OpenCodeClient(settings, MAPPER);
        return new OpenCodeModelCatalog(client, refreshMs);
    }

    private HttpServer startServer(HttpHandler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", handler);
        httpServer.start();
        return httpServer;
    }

    private static String modelListJson(String... models) {
        StringBuilder sb = new StringBuilder("{\"location\":{},\"data\":[");
        for (int i = 0; i < models.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(models[i]);
        }
        sb.append("]}");
        return sb.toString();
    }

    private static OpenCodeModelInfo model(String id, String name, String providerID, String type,
                                           Boolean enabled, String status, List<OpenCodeCost> costs) {
        OpenCodeModelInfo info = new OpenCodeModelInfo();
        info.setId(id);
        info.setName(name);
        info.setProviderID(providerID);
        info.setType(type);
        info.setEnabled(enabled);
        info.setStatus(status);
        info.setCost(costs);
        return info;
    }

    private static List<OpenCodeCost> zeroCost() {
        return Collections.singletonList(cost("0", "0", "0", "0"));
    }

    private static OpenCodeCost cost(String input, String output, String cacheRead, String cacheWrite) {
        OpenCodeCost cost = new OpenCodeCost();
        cost.setInput(new BigDecimal(input));
        cost.setOutput(new BigDecimal(output));
        OpenCodeCost.Cache cache = new OpenCodeCost.Cache();
        cache.setRead(new BigDecimal(cacheRead));
        cache.setWrite(new BigDecimal(cacheWrite));
        cost.setCache(cache);
        return cost;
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
