package io.github.miaiplus;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class GeminiStreamTest {
    @Test public void streamsTextThenEmitsValidatedCallsUsageAndDone() throws Exception {
        String source = event("""
            {"responseId":"fixture","modelVersion":"gemini-fixture","candidates":[{"content":{"parts":[{"text":"Checking "}]}}]}
            """) + event("""
            {"candidates":[{"content":{"parts":[{"text":"the "},{"text":"page","thoughtSignature":"signed-text"},
              {"text":"private ","thought":true}]}}]}
            """) + event("""
            {"candidates":[{"content":{"parts":[{"text":"reasoning","thought":true},{"text":"."},
              {"functionCall":{"name":"lookup","args":{"page":1},"id":"wire-1"},"thoughtSignature":"signed-call"}]}}]}
            """) + event("""
            {"candidates":[{"finishReason":"STOP"}]}
            """) + event("""
            {"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":4,"thoughtsTokenCount":2,"totalTokenCount":16}}
            """);

        AtomicReference<JSONObject> completed = new AtomicReference<>();
        try (GeminiStream stream = new GeminiStream(input(source), completed::set)) {
            StringBuilder partial = new StringBuilder();
            String terminal = readChunk(stream);
            assertNull(completed.get());
            assertTrue(terminal.contains("Checking "));
            while (completed.get() == null) {
                partial.append(terminal);
                terminal = readChunk(stream);
            }
            List<JSONObject> text = chunks(partial.toString());
            assertEquals("assistant", choice(text.get(0)).getJSONObject("delta").getString("role"));
            assertEquals("fixture", text.get(0).getString("id"));
            assertEquals("gemini-fixture", text.get(0).getString("model"));
            assertFalse(partial.toString().contains("tool_calls"));
            assertFalse(partial.toString().contains("[DONE]"));
            assertFalse(partial.toString().contains("thoughtSignature"));
            assertFalse(partial.toString().contains("private"));
            assertFalse(partial.toString().contains("reasoning"));

            terminal += new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(terminal.endsWith("data: [DONE]\n\n"));
            List<JSONObject> chunks = chunks(terminal);
            assertEquals(3, chunks.size());
            JSONObject call = choice(chunks.get(0)).getJSONObject("delta").getJSONArray("tool_calls").getJSONObject(0);
            assertEquals(0, call.getInt("index"));
            assertEquals("wire-1", call.getString("id"));
            assertEquals("lookup", call.getJSONObject("function").getString("name"));
            assertEquals("tool_calls", choice(chunks.get(1)).getString("finish_reason"));
            JSONObject usage = chunks.get(2).getJSONObject("usage");
            assertEquals(0, chunks.get(2).getJSONArray("choices").length());
            assertEquals(10, usage.getInt("prompt_tokens"));
            assertEquals(6, usage.getInt("completion_tokens"));
            assertEquals(16, usage.getInt("total_tokens"));

            JSONObject result = completed.get();
            assertEquals("Checking the page.", GeminiProtocol.message(result).getString("content"));
            assertEquals(16, result.getJSONObject("usageMetadata").getInt("totalTokenCount"));
            JSONArray parts = GeminiProtocol.outputParts(result);
            assertEquals(5, parts.length());
            assertEquals("Checking the ", parts.getJSONObject(0).getString("text"));
            assertEquals("page", parts.getJSONObject(1).getString("text"));
            assertEquals("signed-text", parts.getJSONObject(1).getString("thoughtSignature"));
            assertEquals("private reasoning", parts.getJSONObject(2).getString("text"));
            assertTrue(parts.getJSONObject(2).getBoolean("thought"));
            assertEquals(".", parts.getJSONObject(3).getString("text"));
            assertFalse(parts.getJSONObject(3).optBoolean("thought"));
            assertEquals("signed-call", parts.getJSONObject(4).getString("thoughtSignature"));
        }
    }

    @Test public void failsAtEofWithoutFinishReasonAndDoesNotReleaseCalls() throws Exception {
        String source = event("""
            {"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup","args":{}}}]}}]}
            """);
        assertFailsWithoutReleasingCalls(input(source));
    }

    @Test public void failsAtEofWhenAnEventHasNoBlankLineDelimiter() throws Exception {
        String call = event("""
            {"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup"}}]}}]}
            """);
        String stop = event("""
            {"candidates":[{"finishReason":"STOP"}]}
            """);
        assertFailsWithoutReleasingCalls(input(call + stop.substring(0, stop.length() - 1)));
        assertFailsWithoutReleasingCalls(input(call + stop + "data: {\"usageMetadata\":{}}"));
    }

    @Test public void malformedUtf8InToolArgumentsFailsInsteadOfReplacingBytes() throws Exception {
        byte[] source = event("""
            {"candidates":[{"finishReason":"STOP","content":{"parts":[{"functionCall":{"name":"lookup","args":{"q":"!"}}}]}}]}
            """).getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < source.length; i++) {
            if (source[i] == '!') source[i] = (byte) 0xff;
        }
        assertFailsWithoutReleasingCalls(new ByteArrayInputStream(source));
    }

    @Test public void streamsWithoutResponseIdsGenerateDistinctResponseAndCallIds() throws Exception {
        String source = event("""
            {"candidates":[{"finishReason":"STOP","content":{"parts":[{"functionCall":{"name":"lookup"}}]}}]}
            """);
        List<String> responseIds = new ArrayList<>(), callIds = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            AtomicReference<JSONObject> completed = new AtomicReference<>();
            try (GeminiStream stream = new GeminiStream(input(source), completed::set)) {
                String wire = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(wire.endsWith("data: [DONE]\n\n"));
                String id = completed.get().getString("responseId");
                assertTrue(id.startsWith("gemini-"));
                List<JSONObject> events = chunks(wire);
                for (JSONObject chunk : events) assertEquals(id, chunk.getString("id"));
                responseIds.add(id);
                callIds.add(choice(events.get(1)).getJSONObject("delta").getJSONArray("tool_calls")
                    .getJSONObject(0).getString("id"));
            }
        }
        assertNotEquals(responseIds.get(0), responseIds.get(1));
        assertNotEquals(callIds.get(0), callIds.get(1));
    }

    @Test public void laterStopCannotMaskEarlierIncompleteFinish() throws Exception {
        String source = event("""
            {"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup","args":{}}}]},"finishReason":"MAX_TOKENS"}]}
            """) + event("""
            {"candidates":[{"finishReason":"STOP"}]}
            """);
        assertFailsWithoutReleasingCalls(input(source));
    }

    private static void assertFailsWithoutReleasingCalls(ByteArrayInputStream source) throws IOException {
        try (GeminiStream stream = new GeminiStream(source, ignored -> fail("Incomplete response cached"))) {
            StringBuilder wire = new StringBuilder();
            assertThrows(IOException.class, () -> {
                byte[] buffer = new byte[4096];
                for (int count; (count = stream.read(buffer)) >= 0;)
                    wire.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
            });
            assertFalse(wire.toString().contains("tool_calls"));
            assertFalse(wire.toString().contains("[DONE]"));
        }
    }

    private static String event(String json) throws Exception {
        return "data: " + new JSONObject(json) + "\n\n";
    }

    private static ByteArrayInputStream input(String source) {
        return new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8));
    }

    private static String readChunk(GeminiStream stream) throws IOException {
        byte[] buffer = new byte[4096];
        int count = stream.read(buffer);
        assertTrue("Expected another chunk", count > 0);
        return new String(buffer, 0, count, StandardCharsets.UTF_8);
    }

    private static List<JSONObject> chunks(String wire) throws Exception {
        List<JSONObject> chunks = new ArrayList<>();
        for (String line : wire.split("\n"))
            if (line.startsWith("data: {")) chunks.add(new JSONObject(line.substring(6)));
        return chunks;
    }

    private static JSONObject choice(JSONObject chunk) throws Exception {
        return chunk.getJSONArray("choices").getJSONObject(0);
    }
}
