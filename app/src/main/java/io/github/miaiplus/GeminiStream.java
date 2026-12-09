package io.github.miaiplus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** Translates streamGenerateContent SSE: text reaches the host immediately, tool calls after a validated finish. */
public final class GeminiStream extends InputStream {
    private static final String HEARTBEAT = ": keep-alive\n\n";
    private static final int MAX_CHARACTERS = 2_000_000;

    private final BufferedReader reader;
    private final Consumer<JSONObject> completed;
    private final JSONArray parts = new JSONArray();
    private JSONObject usage;
    // Unique until the stream names its response, so synthetic call IDs never collide across responses.
    private String id = "gemini-" + UUID.randomUUID(), model = "", finishReason;
    /** The trailing plain-text run, appended in place instead of recopying the accumulated text per delta. */
    private StringBuilder tail;
    private boolean tailThought;
    private byte[] pending = new byte[0];
    private int offset, received;
    private boolean skipLineFeed, started, ended, finished;
    private IOException failure;

    public GeminiStream(InputStream input, Consumer<JSONObject> completed) {
        // Malformed bytes fail the stream instead of silently becoming U+FFFD inside tool arguments.
        reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)));
        this.completed = Objects.requireNonNull(completed);
    }

    @Override public int read() throws IOException {
        if (!availableChunk()) return -1;
        return pending[offset++] & 255;
    }

    @Override public int read(byte[] target, int start, int length) throws IOException {
        Objects.checkFromIndexSize(start, length, target.length);
        if (length == 0) return 0;
        if (!availableChunk()) return -1;
        int count = Math.min(length, pending.length - offset);
        System.arraycopy(pending, offset, target, start, count);
        offset += count;
        return count;
    }

    private String line() throws IOException {
        StringBuilder line = new StringBuilder();
        boolean any = false;
        for (int c; (c = reader.read()) != -1; ) {
            any = true;
            if (++received > MAX_CHARACTERS) throw new IOException("Gemini 流响应过大");
            if (received == 1 && c == '\ufeff') continue;
            if (skipLineFeed) {
                skipLineFeed = false;
                if (c == '\n') continue;
            }
            if (c == '\r' || c == '\n') {
                skipLineFeed = c == '\r';
                return line.toString();
            }
            line.append((char)c);
        }
        return any ? line.toString() : null;
    }

    private String nextChunk() throws Exception {
        if (ended) return finish();
        StringBuilder data = new StringBuilder();
        boolean hasData = false;
        while (true) {
            String line = line();
            if (line == null) {
                ended = true;
                // An event is complete only at its blank-line delimiter; EOF inside one is a truncated stream.
                if (hasData) throw new IOException("Gemini 流提前结束");
                return finish();
            }
            if (line.isEmpty()) break;
            if (line.startsWith("data:")) {
                if (hasData) data.append('\n');
                data.append(line.substring(line.length() > 5 && line.charAt(5) == ' ' ? 6 : 5));
                hasData = true;
            }
        }
        if (!hasData || data.toString().isBlank()) return HEARTBEAT;
        return event(AnthropicProtocol.parseObject(data.toString()));
    }

    private String event(JSONObject event) throws Exception {
        if (event.has("error")) throw new IOException("Gemini 请求失败");
        JSONObject feedback = event.optJSONObject("promptFeedback");
        if (feedback != null && feedback.has("blockReason")) throw new IOException("Gemini 拒绝了请求");
        String responseId = event.optString("responseId", "");
        // Chunk IDs stay fixed once forwarded; a late responseId must not change them midstream.
        if (!responseId.isBlank() && !started) id = responseId;
        model = event.optString("modelVersion", model);
        if (event.optJSONObject("usageMetadata") != null) usage = event.getJSONObject("usageMetadata");
        StringBuilder wire = new StringBuilder();
        if (!started) {
            started = true;
            wire.append(chunk(new JSONObject().put("role", "assistant"), null));
        }
        JSONArray candidates = event.optJSONArray("candidates");
        if (candidates != null && candidates.length() > 0) {
            JSONObject candidate = candidates.getJSONObject(0);
            JSONObject content = candidate.optJSONObject("content");
            JSONArray incoming = content == null ? null : content.optJSONArray("parts");
            if (incoming != null && incoming.length() > 0 && finishReason != null)
                throw new IOException("Gemini 流在结束后仍有内容");
            if (incoming != null) for (int i = 0; i < incoming.length(); i++) {
                JSONObject part = incoming.getJSONObject(i);
                add(part);
                if (part.has("text") && !part.optBoolean("thought") && !part.getString("text").isEmpty())
                    wire.append(chunk(new JSONObject().put("content", part.getString("text")), null));
            }
            String reason = candidate.optString("finishReason", "");
            if (!reason.isEmpty()) {
                // The first terminal state is final: a later STOP must not mask MAX_TOKENS or SAFETY.
                if (finishReason != null && !finishReason.equals(reason)) throw new IOException("Gemini 流结束状态冲突");
                finishReason = reason;
            }
        }
        return wire.length() == 0 ? HEARTBEAT : wire.toString();
    }

    /** Coalesce plain text deltas, but never merge a part that carries a thought signature. */
    private void add(JSONObject part) throws Exception {
        if (plainText(part)) {
            boolean thought = part.optBoolean("thought");
            if (tail != null && tailThought == thought) {
                tail.append(part.getString("text"));
                return;
            }
            commitTail();
            tail = new StringBuilder(part.getString("text"));
            tailThought = thought;
            return;
        }
        commitTail();
        parts.put(part);
    }

    private void commitTail() throws Exception {
        if (tail == null) return;
        JSONObject text = new JSONObject().put("text", tail.toString());
        if (tailThought) text.put("thought", true);
        parts.put(text);
        tail = null;
    }

    private static boolean plainText(JSONObject part) {
        for (var keys = part.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (!key.equals("text") && !key.equals("thought")) return false;
        }
        return part.opt("text") instanceof String;
    }

    private String finish() throws Exception {
        if (finishReason == null) throw new IOException("Gemini 流提前结束");
        commitTail();
        JSONObject candidate = new JSONObject().put("content", new JSONObject().put("role", "model").put("parts", parts))
            .put("finishReason", finishReason);
        JSONObject response = new JSONObject().put("candidates", new JSONArray().put(candidate))
            .put("responseId", id).put("modelVersion", model);
        if (usage != null) response.put("usageMetadata", usage);
        JSONObject message = GeminiProtocol.message(response);
        JSONArray calls = message.optJSONArray("tool_calls");
        StringBuilder wire = new StringBuilder();
        if (!started) wire.append(chunk(new JSONObject().put("role", "assistant"), null));
        if (calls != null) for (int i = 0; i < calls.length(); i++) {
            JSONObject call = calls.getJSONObject(i).put("index", i);
            wire.append(chunk(new JSONObject().put("tool_calls", new JSONArray().put(call)), null));
        }
        wire.append(chunk(new JSONObject(), calls == null ? "stop" : "tool_calls"));
        if (usage != null) {
            wire.append("data: ").append(chunkHeader().put("choices", new JSONArray())
                .put("usage", GeminiProtocol.usage(response))).append("\n\n");
        }
        wire.append("data: [DONE]\n\n");
        completed.accept(response);
        finished = true;
        return wire.toString();
    }

    private boolean availableChunk() throws IOException {
        if (failure != null) throw failure;
        if (offset < pending.length) return true;
        if (finished) return false;
        try {
            pending = nextChunk().getBytes(StandardCharsets.UTF_8);
            offset = 0;
            return true;
        } catch (IOException e) {
            failure = e;
            throw e;
        } catch (Exception invalid) {
            failure = new IOException("Gemini 流格式无效或消息未完成");
            throw failure;
        }
    }

    private JSONObject chunkHeader() throws Exception {
        return new JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", 0).put("model", model);
    }

    private String chunk(JSONObject delta, String reason) throws Exception {
        JSONObject choice = new JSONObject().put("index", 0).put("delta", delta)
            .put("finish_reason", reason == null ? JSONObject.NULL : reason);
        return "data: " + chunkHeader().put("choices", new JSONArray().put(choice)) + "\n\n";
    }

    @Override public void close() throws IOException { reader.close(); }
}
