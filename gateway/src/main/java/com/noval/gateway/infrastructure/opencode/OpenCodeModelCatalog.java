package com.noval.gateway.infrastructure.opencode;

import com.noval.gateway.domain.model.Capability;
import com.noval.gateway.domain.model.ModelSpec;
import com.noval.gateway.domain.model.ProviderType;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeCost;
import com.noval.gateway.infrastructure.opencode.dto.OpenCodeModelInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * OpenCode free chat model catalog.
 *
 * Dynamically refreshes from GET /api/model every modelRefreshMs, filters free chat models
 * for providerID=opencode, and falls back to a built-in v2.4.2 free-model snapshot when the
 * local server is unavailable or returns an empty list.
 */
public class OpenCodeModelCatalog {

    private static final Logger log = LoggerFactory.getLogger(OpenCodeModelCatalog.class);

    public static final String MODEL_PREFIX = "OPENCODE/";
    public static final long DEFAULT_REFRESH_MS = 300000L;
    private static final long RETRY_MS = 30000L;
    private static final String API_PROVIDER_ID = "opencode";

    private static final List<ModelSpec> FALLBACK_MODELS = Collections.unmodifiableList(Arrays.asList(
            model("big-pickle", "Big Pickle"),
            model("deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash 1214 Free"),
            model("muse-ember-1.1-free", "Muse Ember 1.1 Free"),
            model("flint-v1.1-free", "Flint 1.1 Free"),
            model("hy4-flash-free", "Hy4.1 flash Free"),
            model("iceman-free", "Iceman Free"),
            model("nemotron-3.5-super-vl-free", "Nemotron 3.5 Super VL Free"),
            model("mimo-v2.6-flash-free", "MiMo-V2.6-Flash Free"),
            model("nemotron-3.5-lightning-free", "Nemotron 3.5 Lightning Free")
    ));

    private final OpenCodeClient client;
    private final long refreshMs;
    private final Object refreshLock = new Object();

    private volatile List<ModelSpec> snapshot = FALLBACK_MODELS;
    private volatile long nextRefreshAt = 0L;

    public OpenCodeModelCatalog(OpenCodeClient client, long refreshMs) {
        this.client = client;
        this.refreshMs = refreshMs > 0 ? refreshMs : DEFAULT_REFRESH_MS;
    }

    public static List<ModelSpec> getFallbackModels() {
        return FALLBACK_MODELS;
    }

    public List<ModelSpec> getSupportedModels() {
        refreshIfNeeded();
        return snapshot;
    }

    public boolean containsModel(String bareModelId) {
        if (bareModelId == null || bareModelId.isEmpty()) {
            return false;
        }
        refreshIfNeeded();
        String canonicalId = MODEL_PREFIX + bareModelId;
        for (ModelSpec spec : snapshot) {
            if (canonicalId.equals(spec.getId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Filter GET /api/model entries to enabled free chat models for providerID=opencode.
     */
    static List<ModelSpec> filterFreeModels(List<OpenCodeModelInfo> infos) {
        if (infos == null || infos.isEmpty()) {
            return Collections.emptyList();
        }
        List<ModelSpec> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (OpenCodeModelInfo info : infos) {
            if (!isFreeChatModel(info)) {
                continue;
            }
            String id = info.getId();
            if (!seen.add(id)) {
                continue;
            }
            String name = info.getName();
            if (name == null || name.trim().isEmpty()) {
                name = id;
            }
            result.add(new ModelSpec(MODEL_PREFIX + id, name, ProviderType.OPENCODE,
                    EnumSet.of(Capability.CHAT)));
        }
        return result;
    }

    static boolean isFreeChatModel(OpenCodeModelInfo info) {
        if (info == null || info.getId() == null || info.getId().isEmpty()) {
            return false;
        }
        if (!API_PROVIDER_ID.equalsIgnoreCase(info.getProviderID())) {
            return false;
        }
        if (!"chat".equalsIgnoreCase(info.getType())) {
            return false;
        }
        if (!Boolean.TRUE.equals(info.getEnabled())) {
            return false;
        }
        if ("deprecated".equalsIgnoreCase(info.getStatus())) {
            return false;
        }

        List<OpenCodeCost> costs = info.getCost();
        if (costs != null && !costs.isEmpty()) {
            for (OpenCodeCost cost : costs) {
                if (cost == null) {
                    return false;
                }
                if (!isZero(cost.getInput()) || !isZero(cost.getOutput())) {
                    return false;
                }
                if (cost.getCache() != null
                        && (!isZero(cost.getCache().getRead()) || !isZero(cost.getCache().getWrite()))) {
                    return false;
                }
            }
            return true;
        }

        // Fallback when cost metadata is absent.
        return info.getId().toLowerCase().endsWith("-free");
    }

    private void refreshIfNeeded() {
        long now = System.currentTimeMillis();
        if (now < nextRefreshAt) {
            return;
        }
        synchronized (refreshLock) {
            now = System.currentTimeMillis();
            if (now < nextRefreshAt) {
                return;
            }
            try {
                List<OpenCodeModelInfo> infos = client.fetchModels();
                List<ModelSpec> filtered = filterFreeModels(infos);
                if (filtered.isEmpty()) {
                    // Newly started serve instances can briefly return an empty list; do not
                    // overwrite a valid snapshot with empty data.
                    log.warn("OpenCode model list is empty; keeping existing catalog ({} models)", snapshot.size());
                    nextRefreshAt = now + RETRY_MS;
                    return;
                }
                snapshot = Collections.unmodifiableList(new ArrayList<>(filtered));
                nextRefreshAt = now + refreshMs;
                log.debug("Refreshed OpenCode model catalog: {} free chat models", snapshot.size());
            } catch (Exception e) {
                log.warn("Failed to refresh OpenCode models from {}: {}; keeping existing catalog ({} models)",
                        client.getBaseUrl(), e.getMessage(), snapshot.size());
                nextRefreshAt = now + RETRY_MS;
            }
        }
    }

    private static boolean isZero(BigDecimal value) {
        return value == null || value.compareTo(BigDecimal.ZERO) == 0;
    }

    private static ModelSpec model(String id, String name) {
        return new ModelSpec(MODEL_PREFIX + id, name, ProviderType.OPENCODE, EnumSet.of(Capability.CHAT));
    }
}
