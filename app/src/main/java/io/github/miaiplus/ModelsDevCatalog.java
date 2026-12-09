package io.github.miaiplus;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Immutable, reduced models.dev capability snapshot. Remote data never supplies request field names. */
final class ModelsDevCatalog {
    private static final int MAX_CHARACTERS = 32 * 1024 * 1024;
    private static final int MAX_PROVIDERS = 1024;
    private static final int MAX_MODELS = 50_000;
    private static final List<String> EFFORTS = List.of("none", "minimal", "low", "medium", "high", "xhigh", "max");
    private static final String ANTHROPIC_ADAPTER = "@ai-sdk/anthropic";
    private static final String GOOGLE_ADAPTER = "@ai-sdk/google";
    private static final Set<String> REFERENCE_PROVIDERS = Set.of("openai", "deepseek", "alibaba", "anthropic", "google");
    private static final ReasoningPolicy.Plan DEFAULT = new ReasoningPolicy.Plan(List.of("default"), "default", false, false);
    private static final Capability NO_EFFORT = new Capability(DEFAULT, DEFAULT, DEFAULT, DEFAULT);
    private static volatile ModelsDevCatalog snapshot;
    private final Map<String, Map<String, Capability>> endpoints;
    private final Map<String, Map<String, Capability>> messagesEndpoints;
    private final Map<String, Map<String, Capability>> geminiEndpoints;
    private final Map<String, Map<String, Capability>> originals;
    /** Wire protocol implied by the adapter that serves a model at a listed address; "" when providers disagree. */
    private final Map<String, Map<String, String>> protocols;
    private final int providerCount, modelCount;

    private record Capability(ReasoningPolicy.Plan chat, ReasoningPolicy.Plan responses, ReasoningPolicy.Plan messages,
        ReasoningPolicy.Plan gemini) {
        ReasoningPolicy.Plan forApi(String api) {
            return switch (api) {
                case "chat" -> chat;
                case "responses" -> responses;
                case "anthropic" -> messages;
                case "gemini" -> gemini;
                default -> DEFAULT;
            };
        }
    }
    private ModelsDevCatalog(Map<String, Map<String, Capability>> endpoints,
        Map<String, Map<String, Capability>> messagesEndpoints, Map<String, Map<String, Capability>> geminiEndpoints,
        Map<String, Map<String, Capability>> originals, Map<String, Map<String, String>> protocols, int providers, int models) {
        this.endpoints = freeze(endpoints);
        this.messagesEndpoints = freeze(messagesEndpoints);
        this.geminiEndpoints = freeze(geminiEndpoints);
        this.originals = freeze(originals);
        this.protocols = freeze(protocols);
        providerCount = providers; modelCount = models;
    }
    private static <T> Map<String, Map<String, T>> freeze(Map<String, Map<String, T>> source) {
        Map<String, Map<String, T>> result = new HashMap<>();
        source.forEach((key, value) -> result.put(key, Map.copyOf(value)));
        return Map.copyOf(result);
    }
    static ModelsDevCatalog current() { return snapshot; }
    static void publish(ModelsDevCatalog catalog) { snapshot = catalog; }
    static ReasoningPolicy.Plan resolve(String endpoint, String model, String api) {
        ModelsDevCatalog current = snapshot;
        return current == null ? null : current.find(endpoint, model, api);
    }
    /** Auto-protocol evidence from the exact listed address and model ID; null when the catalog has none. */
    static String protocol(String endpoint, String model) {
        ModelsDevCatalog current = snapshot;
        if (current == null || model == null || endpoint == null) return null;
        Map<String, String> listed = current.protocols.get(messagesBase(endpoint(endpoint)));
        if (listed == null) return null;
        String found = listed.get(model.trim());
        return found == null || found.isEmpty() ? null : found;
    }
    int providerCount() { return providerCount; }
    int modelCount() { return modelCount; }

    static ModelsDevCatalog parse(String json) throws Exception {
        if (json == null || json.length() > MAX_CHARACTERS) throw new IllegalArgumentException("Catalog size");
        JSONTokener tokener = new JSONTokener(json);
        Object parsed = tokener.nextValue();
        if (!(parsed instanceof JSONObject root) || tokener.nextClean() != 0)
            throw new IllegalArgumentException("Catalog JSON");
        if (root.length() == 0 || root.length() > MAX_PROVIDERS) throw new IllegalArgumentException("Catalog providers");
        Map<String, Map<String, Capability>> endpoints = new HashMap<>(), messagesEndpoints = new HashMap<>(),
            geminiEndpoints = new HashMap<>(), originals = new HashMap<>();
        Map<String, Map<String, String>> protocols = new HashMap<>();
        int models = 0;
        for (java.util.Iterator<String> providers = root.keys(); providers.hasNext();) {
            String providerId = providers.next();
            identity(providerId);
            JSONObject provider = root.getJSONObject(providerId);
            JSONObject entries = provider.getJSONObject("models");
            String providerNpm = provider.optString("npm");
            String base = endpoint(provider.optString("api", "openai".equals(providerId) ? "https://api.openai.com/v1" : ""));
            for (java.util.Iterator<String> ids = entries.keys(); ids.hasNext();) {
                String modelId = ids.next();
                if (++models > MAX_MODELS) throw new IllegalArgumentException("Catalog models");
                identity(modelId);
                JSONObject model = entries.getJSONObject(modelId);
                if (model.has("id") && !modelId.equals(model.getString("id")))
                    throw new IllegalArgumentException("Catalog model identity");
                JSONObject override = model.optJSONObject("provider");
                String npm = override != null && override.has("npm") ? override.getString("npm") : providerNpm;
                String address = override != null && override.has("api") ? endpoint(override.getString("api")) : base;
                String shape = override != null && override.has("shape") ? override.getString("shape") : provider.optString("shape");
                Capability capability = new Capability(plan(providerId, modelId, model, npm, shape, "chat"),
                    plan(providerId, modelId, model, npm, shape, "responses"),
                    plan(providerId, modelId, model, npm, shape, "anthropic"),
                    plan(providerId, modelId, model, npm, shape, "gemini"));
                // A model redirected to Anthropic (for example) must not inherit its parent's OpenAI adapter.
                if (!base.isEmpty() && !base.equals(address)) put(endpoints, base, modelId, NO_EFFORT);
                if (!address.isEmpty()) put(endpoints, address, modelId, capability);
                // Compare Messages contracts at their wire route without merging Chat entries into them.
                String messagesBase = messagesBase(base), messagesAddress = messagesBase(address);
                if (ANTHROPIC_ADAPTER.equals(providerNpm) && !messagesBase.isEmpty()
                    && (!ANTHROPIC_ADAPTER.equals(npm) || !messagesBase.equals(messagesAddress)))
                    put(messagesEndpoints, messagesBase, modelId, NO_EFFORT);
                if (ANTHROPIC_ADAPTER.equals(npm) && !messagesAddress.isEmpty())
                    put(messagesEndpoints, messagesAddress, modelId, capability);
                // Native Gemini gateways are compared at their generateContent base, separately from Chat routes.
                if (GOOGLE_ADAPTER.equals(providerNpm) && !base.isEmpty() && (!GOOGLE_ADAPTER.equals(npm) || !base.equals(address)))
                    put(geminiEndpoints, base, modelId, NO_EFFORT);
                if (GOOGLE_ADAPTER.equals(npm) && !address.isEmpty()) put(geminiEndpoints, address, modelId, capability);
                String wire = wireProtocol(npm, shape);
                if (wire != null && !address.isEmpty()) {
                    Map<String, String> listed = protocols.computeIfAbsent(messagesAddress, ignored -> new HashMap<>());
                    String previous = listed.putIfAbsent(modelId, wire);
                    if (previous != null && !previous.equals(wire)) listed.put(modelId, "");
                }
                if (REFERENCE_PROVIDERS.contains(providerId))
                    originals.computeIfAbsent(providerId, ignored -> new HashMap<>()).put(modelId, capability);
            }
        }
        if (models == 0) throw new IllegalArgumentException("Catalog empty");
        return new ModelsDevCatalog(endpoints, messagesEndpoints, geminiEndpoints, originals, protocols, root.length(), models);
    }
    /** Only adapters with an unambiguous wire format count as protocol evidence. */
    private static String wireProtocol(String npm, String shape) {
        if (ANTHROPIC_ADAPTER.equals(npm)) return shape.isEmpty() ? "anthropic" : null;
        if (GOOGLE_ADAPTER.equals(npm)) return shape.isEmpty() ? "gemini" : null;
        if ("@ai-sdk/openai-compatible".equals(npm)) return shape.isEmpty() || shape.equals("completions") ? "chat"
            : shape.equals("responses") ? "responses" : null;
        return null;
    }
    private static void identity(String value) {
        if (value.isEmpty() || value.length() > 512 || !value.equals(value.trim()))
            throw new IllegalArgumentException("Catalog identity");
    }
    private static void put(Map<String, Map<String, Capability>> index, String endpoint, String model, Capability value) {
        Map<String, Capability> entries = index.computeIfAbsent(endpoint, ignored -> new HashMap<>());
        Capability previous = entries.putIfAbsent(model, value);
        // Several providers can share an address; inconsistent contracts must never become a union.
        if (previous != null && !previous.equals(value)) entries.put(model, NO_EFFORT);
    }
    ReasoningPolicy.Plan find(String endpoint, String model, String api) {
        if (model == null) return null;
        String id = model.trim();
        String base = endpoint(endpoint);
        if ("anthropic".equals(api)) return findMessages(base, id);
        if ("gemini".equals(api)) return findGemini(base, id);
        Map<String, Capability> exact = endpoints.get(base);
        if (exact != null) {
            Capability found = exact.get(id);
            return found == null ? null : found.forApi(api);
        }
        // Unknown compatible gateways retain established official-model semantics, never provider unions.
        String provider = null;
        for (String prefix : List.of("openai/", "deepseek/", "qwen/", "alibaba/")) {
            if (id.startsWith(prefix)) {
                provider = prefix.equals("qwen/") || prefix.equals("alibaba/") ? "alibaba" : prefix.substring(0, prefix.length() - 1);
                id = id.substring(prefix.length()); break;
            }
        }
        if (provider != null) {
            Capability found = originals.getOrDefault(provider, Map.of()).get(id);
            return found == null ? null : found.forApi(api);
        }
        Capability result = null;
        for (var entry : originals.entrySet()) {
            if ("anthropic".equals(entry.getKey()) || "google".equals(entry.getKey())) continue;
            Capability found = entry.getValue().get(id);
            if (found == null) continue;
            if (result != null && !result.equals(found)) return DEFAULT;
            result = found;
        }
        return result == null ? null : result.forApi(api);
    }
    private ReasoningPolicy.Plan findMessages(String endpoint, String id) {
        String base = messagesBase(endpoint);
        Map<String, Capability> exact = messagesEndpoints.get(base);
        if (exact != null) {
            Capability found = exact.get(id);
            return found == null ? null : found.messages();
        }
        if (endpoints.containsKey(base) || endpoints.containsKey(base + "/v1/messages")) return DEFAULT;
        // Unknown Messages endpoints use the Anthropic catalog entry for the exact model ID.
        if (id.startsWith("anthropic/")) id = id.substring("anthropic/".length());
        Capability found = originals.getOrDefault("anthropic", Map.of()).get(id);
        return found == null ? null : found.messages();
    }
    private ReasoningPolicy.Plan findGemini(String endpoint, String id) {
        Map<String, Capability> exact = geminiEndpoints.get(endpoint);
        String bare = id.startsWith("models/") ? id.substring("models/".length()) : id;
        if (exact != null) {
            // The listed ID wins; models/x and x name the same resource.
            Capability found = exact.containsKey(id) ? exact.get(id) : exact.get(bare);
            return found == null ? null : found.gemini();
        }
        id = bare;
        // An address listed only for another adapter does not speak generateContent's thinkingLevel contract.
        if (endpoints.containsKey(endpoint)) return DEFAULT;
        // Unknown generateContent endpoints use the Google catalog entry for the exact model ID.
        if (id.startsWith("google/")) id = id.substring("google/".length());
        Capability found = originals.getOrDefault("google", Map.of()).get(id);
        return found == null ? null : found.gemini();
    }
    private static String messagesBase(String endpoint) {
        String suffix = "/v1/messages";
        return endpoint.endsWith(suffix) ? endpoint.substring(0, endpoint.length() - suffix.length()) : endpoint;
    }
    private static ReasoningPolicy.Plan plan(String provider, String id, JSONObject model, String npm, String shape,
        String api) throws Exception {
        boolean messages = "anthropic".equals(api), gemini = "gemini".equals(api);
        if (messages) {
            if (!ANTHROPIC_ADAPTER.equals(npm) || !shape.isEmpty()) return DEFAULT;
        } else if (gemini) {
            if (!GOOGLE_ADAPTER.equals(npm) || !shape.isEmpty()) return DEFAULT;
        } else {
            if (!(npm.equals("@ai-sdk/openai") || npm.equals("@ai-sdk/openai-compatible"))) return DEFAULT;
            if (!shape.isEmpty() && !(shape.equals("responses") && api.equals("responses"))
                && !(shape.equals("completions") && api.equals("chat"))) return DEFAULT;
        }
        if (model.has("type") && !Set.of("text", "chat").contains(model.optString("type"))) return DEFAULT;
        if (!Boolean.TRUE.equals(model.opt("reasoning"))) return DEFAULT;
        JSONArray options = model.optJSONArray("reasoning_options");
        if (options == null) return DEFAULT;
        Set<String> supported = new LinkedHashSet<>();
        boolean toggle = false;
        for (int i = 0; i < options.length(); i++) {
            JSONObject option = options.optJSONObject(i);
            if (option == null) continue;
            if ("toggle".equals(option.optString("type"))) toggle = true;
            if (!"effort".equals(option.optString("type"))) continue;
            JSONArray values = option.optJSONArray("values");
            if (values == null) continue;
            for (int j = 0; j < values.length(); j++) {
                Object value = values.opt(j);
                if (value instanceof String effort && EFFORTS.contains(effort)) supported.add(effort);
            }
        }
        if (messages) {
            List<String> choices = new ArrayList<>(List.of("default"));
            for (String effort : ReasoningPolicy.ANTHROPIC_EFFORTS) if (supported.contains(effort)) choices.add(effort);
            return choices.size() == 1 ? DEFAULT : new ReasoningPolicy.Plan(choices, "anthropic", false, false);
        }
        if (gemini) {
            // Effort values map to thinkingConfig.thinkingLevel; toggle-only models (Gemma) keep the model default.
            List<String> choices = new ArrayList<>(List.of("default"));
            for (String effort : ReasoningPolicy.GEMINI_LEVELS) if (supported.contains(effort)) choices.add(effort);
            return choices.size() == 1 ? DEFAULT : new ReasoningPolicy.Plan(choices, "gemini", false, false);
        }
        boolean qwen = provider.equals("alibaba") && id.startsWith("qwen");
        boolean deepseek = provider.equals("deepseek") && id.startsWith("deepseek");
        if (qwen && api.equals("chat") && toggle)
            return new ReasoningPolicy.Plan(List.of("default", "off", "on"), "qwen", false, false);
        List<String> choices = new ArrayList<>(List.of("default"));
        if (deepseek && api.equals("chat") && toggle && !supported.isEmpty()) supported.add("none");
        for (String effort : EFFORTS) if (supported.contains(effort)) choices.add(effort);
        boolean openai = npm.equals("@ai-sdk/openai");
        boolean stripSampling = Boolean.FALSE.equals(model.opt("temperature")) || openai || deepseek;
        String wire = deepseek && api.equals("chat") && toggle && choices.size() > 1 ? "deepseek" : "standard";
        return new ReasoningPolicy.Plan(choices, wire, stripSampling, openai);
    }
    private static String endpoint(String value) {
        try {
            URI uri = new URI(value.trim());
            String scheme = uri.getScheme(), host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) return "";
            // Version suffixes are not identity: /v1 for OpenAI-style bases, /v1beta for generateContent bases.
            String path = uri.getRawPath().replaceAll("/+$", "").replaceFirst("/v1(beta)?$", "");
            int port = uri.getPort();
            if (port == 443 && scheme.equalsIgnoreCase("https") || port == 80 && scheme.equalsIgnoreCase("http")) port = -1;
            return scheme.toLowerCase(Locale.ROOT) + "://" + host.toLowerCase(Locale.ROOT)
                + (port == -1 ? "" : ":" + port) + path;
        } catch (Exception invalid) { return ""; }
    }
}
