package io.github.miaiplus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Converts the shared Chat Completions representation to and from Gemini generateContent. */
public final class GeminiProtocol {
    static final String HISTORY = "_gemini_parts";
    /** Documented placeholder for a function call whose original thought signature is unavailable. */
    static final String SKIP_SIGNATURE = "skip_thought_signature_validator";
    private static final String CALL_PREFIX = "gemini_call_";
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif");

    private GeminiProtocol() {}

    /** Accepts a host root or a versioned base such as https://generativelanguage.googleapis.com/v1beta. */
    static String base(String endpoint) {
        String path = URI.create(endpoint).getRawPath();
        if (path != null && (path.endsWith("/v1beta") || path.endsWith("/v1"))) return endpoint;
        return endpoint + "/v1beta";
    }

    /**
     * The URL resource path, as the AI SDK Google provider builds it: plain IDs live under models/, while IDs that
     * already contain a path (models/x, or a gateway's google/x) are used verbatim.
     */
    static String modelPath(String model) {
        String id = model == null ? "" : model.trim();
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._@-]*(/[A-Za-z0-9][A-Za-z0-9._@-]*)*"))
            throw new IllegalArgumentException("Gemini 模型名称无效");
        return id.contains("/") ? id : "models/" + id;
    }

    /** Gemini 3+ accepts images nested in functionResponse.parts; older models only take them as sibling parts. */
    static boolean nestedFunctionMedia(String model) {
        String id = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        String family = id.substring(id.lastIndexOf('/') + 1);
        return !(family.startsWith("gemini-1") || family.startsWith("gemini-2") || family.startsWith("gemma-"));
    }

    public static JSONObject request(JSONObject chat) throws Exception {
        JSONObject body = new JSONObject();
        JSONArray messages = chat.getJSONArray("messages");
        JSONArray system = new JSONArray(), contents = new JSONArray();
        Map<String, String> names = new HashMap<>();
        Map<String, Integer> order = new HashMap<>();
        boolean nested = nestedFunctionMedia(chat.optString("model"));
        List<Result> results = new ArrayList<>();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.getJSONObject(i);
            String role = message.getString("role");
            if ("tool".equals(role)) {
                String id = nonBlank(message, "tool_call_id");
                results.add(new Result(order.getOrDefault(id, Integer.MAX_VALUE), results.size(),
                    functionResponse(message, names, nested)));
                continue;
            }
            flushResults(contents, results);
            switch (role) {
                case "system", "developer" -> append(system, parts(message.opt("content"), false));
                case "user" -> addTurn(contents, "user", parts(message.opt("content"), true));
                case "assistant" -> addTurn(contents, "model", modelParts(message, names, order));
                default -> throw new IllegalArgumentException("Gemini 不支持该消息角色");
            }
        }
        flushResults(contents, results);
        if (contents.length() == 0) throw new IllegalArgumentException("Gemini 请求缺少对话内容");
        if (system.length() > 0) body.put("systemInstruction", new JSONObject().put("parts", system));
        body.put("contents", contents);
        addTools(body, chat);
        // Chat token caps budget visible text only; Gemini thinking shares maxOutputTokens, so use the model limit.
        JSONObject generation = new JSONObject();
        JSONObject format = chat.optJSONObject("response_format");
        if (format != null) {
            switch (format.optString("type")) {
                case "json_object" -> generation.put("responseMimeType", "application/json");
                case "json_schema" -> {
                    generation.put("responseMimeType", "application/json");
                    JSONObject schema = format.getJSONObject("json_schema").optJSONObject("schema");
                    if (schema != null) generation.put("responseJsonSchema", schema);
                }
                case "text" -> { }
                default -> throw new IllegalArgumentException("Gemini 不支持该响应格式");
            }
        }
        // Sampling fields are intentionally dropped: Gemini 3+ recommends its defaults and Gemini 4 rejects some.
        if (generation.length() > 0) body.put("generationConfig", generation);
        return body;
    }

    /** One tool result: its call's position in the preceding model turn, arrival order, and converted parts. */
    private record Result(int call, int arrival, JSONArray parts) {}

    /**
     * Results return in call order: ID-less calls (before Gemini 3) are matched by position, so Chat history order,
     * which may differ, must not decide it. Legacy sibling images follow every function response of the turn.
     */
    private static void flushResults(JSONArray contents, List<Result> results) throws Exception {
        if (results.isEmpty()) return;
        results.sort(Comparator.comparingInt(Result::call).thenComparingInt(Result::arrival));
        JSONArray responses = new JSONArray(), media = new JSONArray();
        for (Result result : results) {
            responses.put(result.parts().get(0));
            for (int i = 1; i < result.parts().length(); i++) media.put(result.parts().get(i));
        }
        append(responses, media);
        addTurn(contents, "user", responses);
        results.clear();
    }

    private static void addTurn(JSONArray contents, String role, JSONArray parts) throws Exception {
        if (parts.length() == 0) return;
        JSONObject previous = contents.optJSONObject(contents.length() - 1);
        if (previous != null && role.equals(previous.getString("role"))) append(previous.getJSONArray("parts"), parts);
        else contents.put(new JSONObject().put("role", role).put("parts", parts));
    }

    private static void append(JSONArray target, JSONArray parts) throws Exception {
        for (int i = 0; i < parts.length(); i++) target.put(parts.get(i));
    }

    private static JSONArray modelParts(JSONObject message, Map<String, String> names, Map<String, Integer> order)
        throws Exception {
        JSONArray calls = message.optJSONArray("tool_calls");
        if (calls != null) for (int i = 0; i < calls.length(); i++) {
            JSONObject call = calls.getJSONObject(i);
            if (!"function".equals(call.getString("type"))) throw new IllegalArgumentException("不支持的外部工具类型");
            String id = nonBlank(call, "id");
            names.put(id, nonBlank(call.getJSONObject("function"), "name"));
            order.put(id, i);
        }
        // Replay the received parts verbatim: thought signatures must stay in the part that carried them.
        JSONArray replay = message.optJSONArray(HISTORY);
        if (replay != null) return new JSONArray(replay.toString());
        JSONArray parts = parts(message.opt("content"), false);
        if (calls != null) for (int i = 0; i < calls.length(); i++) {
            JSONObject call = calls.getJSONObject(i), function = call.getJSONObject("function");
            JSONObject functionCall = new JSONObject().put("name", nonBlank(function, "name"))
                .put("args", AnthropicProtocol.parseObject(function.getString("arguments")));
            String id = call.getString("id");
            if (!id.startsWith(CALL_PREFIX)) functionCall.put("id", id);
            JSONObject part = new JSONObject().put("functionCall", functionCall);
            // Only the first call of a step is validated; history without its original signature uses the documented bypass.
            if (i == 0) part.put("thoughtSignature", SKIP_SIGNATURE);
            parts.put(part);
        }
        return parts;
    }

    /** The functionResponse part first, then (for models without nested media) its images as sibling parts. */
    private static JSONArray functionResponse(JSONObject message, Map<String, String> names, boolean nested)
        throws Exception {
        String id = nonBlank(message, "tool_call_id");
        String name = names.get(id);
        if (name == null) throw new IllegalArgumentException("Gemini 工具结果缺少对应的工具调用");
        StringBuilder text = new StringBuilder();
        JSONArray media = new JSONArray();
        Object content = message.opt("content");
        if (content instanceof String value) text.append(value);
        else if (content instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject part = array.getJSONObject(i);
                switch (part.getString("type")) {
                    case "text" -> {
                        if (text.length() > 0) text.append('\n');
                        text.append(part.getString("text"));
                    }
                    case "image_url" -> media.put(image(part.getJSONObject("image_url").getString("url")));
                    default -> throw new IllegalArgumentException("Gemini 不支持该消息内容类型");
                }
            }
        } else if (content != null && content != JSONObject.NULL) throw new IllegalArgumentException("不支持的模型消息内容");
        JSONObject response = new JSONObject().put("name", name)
            .put("response", new JSONObject().put("output", text.toString()));
        if (!id.startsWith(CALL_PREFIX)) response.put("id", id);
        JSONArray result = new JSONArray();
        // Gemini 3+ multimodal function responses carry images in nested parts.
        if (media.length() > 0 && nested) response.put("parts", media);
        result.put(new JSONObject().put("functionResponse", response));
        if (!nested) append(result, media);
        return result;
    }

    private static JSONArray parts(Object content, boolean images) throws Exception {
        JSONArray parts = new JSONArray();
        if (content == null || content == JSONObject.NULL) return parts;
        if (content instanceof String text) {
            if (!text.isEmpty()) parts.put(new JSONObject().put("text", text));
            return parts;
        }
        if (!(content instanceof JSONArray array)) throw new IllegalArgumentException("不支持的模型消息内容");
        for (int i = 0; i < array.length(); i++) {
            JSONObject part = array.getJSONObject(i);
            String type = part.getString("type");
            if ("text".equals(type)) {
                String text = part.getString("text");
                if (!text.isEmpty()) parts.put(new JSONObject().put("text", text));
            } else if (images && "image_url".equals(type)) parts.put(image(part.getJSONObject("image_url").getString("url")));
            else throw new IllegalArgumentException("Gemini 不支持该消息内容类型");
        }
        return parts;
    }

    private static JSONObject image(String url) throws Exception {
        int split = url.indexOf(',');
        if (!url.startsWith("data:") || split <= 5 + ";base64".length() || split == url.length() - 1
            || !url.substring(0, split).endsWith(";base64"))
            throw new IllegalArgumentException("Gemini 图片需要 Base64 数据");
        String mime = url.substring(5, split - ";base64".length());
        if (!IMAGE_TYPES.contains(mime)) throw new IllegalArgumentException("Gemini 不支持该图片格式");
        return new JSONObject().put("inlineData", new JSONObject().put("mimeType", mime).put("data", url.substring(split + 1)));
    }

    private static void addTools(JSONObject body, JSONObject chat) throws Exception {
        JSONArray tools = chat.optJSONArray("tools");
        if (tools == null || tools.length() == 0) return;
        JSONArray declarations = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.getJSONObject(i);
            if (!"function".equals(tool.getString("type"))) throw new IllegalArgumentException("不支持的外部工具类型");
            JSONObject function = tool.getJSONObject("function");
            JSONObject declaration = new JSONObject().put("name", nonBlank(function, "name"));
            declaration.put("description", function.isNull("description") ? "" : function.getString("description"));
            // Full JSON Schema; the legacy "parameters" field accepts only an OpenAPI subset.
            if (!function.isNull("parameters")) declaration.put("parametersJsonSchema", function.getJSONObject("parameters"));
            declarations.put(declaration);
        }
        JSONObject config = new JSONObject();
        Object choice = chat.opt("tool_choice");
        if (choice instanceof JSONObject named) {
            if (!"function".equals(named.getString("type"))) throw new IllegalArgumentException("不支持的外部工具类型");
            config.put("mode", "ANY").put("allowedFunctionNames",
                new JSONArray().put(nonBlank(named.getJSONObject("function"), "name")));
        } else if (choice == null || choice == JSONObject.NULL || "auto".equals(choice)) config.put("mode", "AUTO");
        else if ("required".equals(choice)) config.put("mode", "ANY");
        else if ("none".equals(choice)) config.put("mode", "NONE");
        else throw new IllegalArgumentException("Gemini 不支持该工具选择");
        body.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", declarations)))
            .put("toolConfig", new JSONObject().put("functionCallingConfig", config));
    }

    static String nonBlank(JSONObject object, String field) throws Exception {
        Object value = object.get(field);
        if (!(value instanceof String text) || text.isBlank())
            throw new IllegalArgumentException("Gemini 消息缺少必需字段");
        return text;
    }

    /** Chat-shaped tool calls; Gemini 3+ always sends IDs, older responses get stable synthetic ones. */
    static JSONArray toolCalls(JSONArray parts, String responseId) throws Exception {
        JSONArray calls = new JSONArray();
        HashSet<String> ids = new HashSet<>();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject call = parts.getJSONObject(i).optJSONObject("functionCall");
            if (call == null) continue;
            String id = call.optString("id", "");
            if (id.isBlank()) id = CALL_PREFIX + (responseId == null || responseId.isBlank() ? "" : responseId + "_") + calls.length();
            if (!ids.add(id)) throw new IllegalStateException("Gemini 工具调用 ID 重复");
            JSONObject args = call.isNull("args") ? new JSONObject() : call.getJSONObject("args");
            calls.put(new JSONObject().put("id", id).put("type", "function").put("function",
                new JSONObject().put("name", nonBlank(call, "name")).put("arguments", args.toString())));
        }
        return calls;
    }

    /** The first candidate's parts, which are also the exact replay history. */
    static JSONArray outputParts(JSONObject response) throws Exception {
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) throw new IllegalStateException("Gemini 没有返回候选结果");
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        return parts == null ? new JSONArray() : parts;
    }

    /** Gives an ID-less response a unique ID once, so synthetic call IDs never collide across responses. */
    static String ensureId(JSONObject response) throws Exception {
        String id = response.optString("responseId", "");
        if (id.isBlank()) response.put("responseId", id = "gemini-" + UUID.randomUUID());
        return id;
    }

    /** Thought summaries are never shown; other part kinds stay only in the replay history. */
    static String visibleText(JSONArray parts) throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (part.has("text") && !part.optBoolean("thought")) text.append(part.getString("text"));
        }
        return text.toString();
    }

    static boolean signed(JSONArray parts) {
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part != null && !part.optString("thoughtSignature").isEmpty()) return true;
        }
        return false;
    }

    /** Also assigns a missing responseId in place; callers cache the same object for replay. */
    public static JSONObject message(JSONObject response) throws Exception {
        ensureId(response);
        if (response.has("error") && !response.isNull("error")) throw new IllegalStateException("Gemini 返回错误");
        JSONObject feedback = response.optJSONObject("promptFeedback");
        if (feedback != null && feedback.has("blockReason")) throw new IllegalStateException("Gemini 拒绝了请求，已停止执行");
        JSONArray parts = outputParts(response);
        String reason = response.getJSONArray("candidates").getJSONObject(0).optString("finishReason");
        if (!"STOP".equals(reason)) throw new IllegalStateException("Gemini 请求失败或输出不完整");
        JSONArray calls = toolCalls(parts, response.optString("responseId", ""));
        String text = visibleText(parts);
        if (text.isEmpty() && calls.length() == 0) throw new IllegalStateException("Gemini 没有返回文本或工具调用");
        JSONObject message = new JSONObject().put("role", "assistant").put("content", text).put(HISTORY, parts);
        if (calls.length() > 0) message.put("tool_calls", calls);
        return message;
    }

    /**
     * Gemini has no parallel_tool_calls switch. For a single-action caller, keep the first call and drop the later
     * functionCall parts from the replay history too, so the next turn answers exactly the calls it shows.
     */
    static JSONObject firstCallOnly(JSONObject message) throws Exception {
        JSONArray calls = message.optJSONArray("tool_calls");
        if (calls == null || calls.length() <= 1) return message;
        message.put("tool_calls", new JSONArray().put(calls.get(0)));
        JSONArray parts = message.optJSONArray(HISTORY);
        if (parts != null) {
            JSONArray kept = new JSONArray();
            boolean first = true;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                if (part.has("functionCall")) {
                    if (!first) continue;
                    first = false;
                }
                kept.put(part);
            }
            message.put(HISTORY, kept);
        }
        return message;
    }

    public static JSONObject completion(JSONObject response) throws Exception {
        JSONObject message = message(response);
        message.remove(HISTORY);
        JSONObject choice = new JSONObject().put("index", 0).put("message", message)
            .put("finish_reason", message.has("tool_calls") ? "tool_calls" : "stop");
        JSONObject completion = new JSONObject().put("id", response.optString("responseId", "external-response"))
            .put("object", "chat.completion").put("choices", new JSONArray().put(choice));
        if (response.optJSONObject("usageMetadata") != null) completion.put("usage", usage(response));
        return completion;
    }

    public static JSONObject usage(JSONObject response) throws Exception {
        JSONObject usage = response.getJSONObject("usageMetadata");
        long input = usage.optLong("promptTokenCount") + usage.optLong("toolUsePromptTokenCount");
        long thoughts = usage.optLong("thoughtsTokenCount");
        long output = usage.optLong("candidatesTokenCount") + thoughts;
        JSONObject translated = new JSONObject().put("prompt_tokens", input).put("completion_tokens", output)
            .put("total_tokens", usage.optLong("totalTokenCount", input + output));
        if (usage.has("cachedContentTokenCount"))
            translated.put("prompt_tokens_details", new JSONObject().put("cached_tokens", usage.optLong("cachedContentTokenCount")));
        if (usage.has("thoughtsTokenCount"))
            translated.put("completion_tokens_details", new JSONObject().put("reasoning_tokens", thoughts));
        return translated;
    }
}
