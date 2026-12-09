package io.github.miaiplus;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class ModelProtocolTest {
    @Test public void autoKeepsOfficialHostsNativeAndOtherwiseFollowsModelFamilies() {
        String google = "https://generativelanguage.googleapis.com";
        String googleChat = google + "/v1beta/openai/";
        String anthropic = "https://api.anthropic.com";
        assertEquals("responses", ModelProtocol.resolve("auto", "gpt-6.1-sol"));
        assertEquals("responses", ModelProtocol.resolve("auto", "openai/gpt-6.1-sol"));
        assertEquals("anthropic", ModelProtocol.resolve("auto", "fixture-model", anthropic));
        assertEquals("gemini", ModelProtocol.resolve("auto", "gemma-3-27b-it", google));
        assertEquals("chat", ModelProtocol.resolve("auto", "gemma-3-27b-it", googleChat));
        assertEquals("chat", ModelProtocol.resolve("auto", "google/gemini-4-neon", "https://gateway.example/v1"));
        assertEquals("gemini", ModelProtocol.resolve("auto", "gemini-4-neon", "https://gateway.example"));
        assertEquals("anthropic", ModelProtocol.resolve("auto", "claude-sonnet"));
        assertEquals("anthropic", ModelProtocol.resolve("auto", "anthropic/claude-sonnet"));
        assertEquals("gemini", ModelProtocol.resolve("auto", "models/gemini-4-neon", google));
        assertEquals("chat", ModelProtocol.resolve("auto", "gemini-4-neon", googleChat));
        assertEquals("anthropic", ModelProtocol.resolve("auto", "", anthropic));
        assertEquals("gemini", ModelProtocol.resolve("auto", "", google));
        assertEquals("chat", ModelProtocol.resolve("auto", "", googleChat));
        assertEquals("responses", ModelProtocol.resolve("responses", "provider-alias"));
        assertEquals("anthropic", ModelProtocol.resolve("anthropic", "provider-alias"));
        assertEquals("gemini", ModelProtocol.resolve("gemini", "provider-alias"));
        assertEquals("chat", ModelProtocol.resolve("chat", "gpt-6.1-sol"));
    }

    @Test public void autoUsesExactCatalogAdaptersBeforeModelNamesAndIgnoresConflicts() throws Exception {
        ModelsDevCatalog previous = ModelsDevCatalog.current();
        try {
            ModelsDevCatalog.publish(ModelsDevCatalog.parse("""
                {"gateway":{"npm":"@ai-sdk/openai-compatible","api":"https://gateway.test/v1","models":{
                  "claude-x":{},"response-alias":{"provider":{"shape":"responses"}},"gpt-6-conflict":{},
                  "google/gemini-4-argon":{"provider":{"npm":"@ai-sdk/google","api":"https://gateway.test/gemini/v1beta"}}}},
                 "messages":{"npm":"@ai-sdk/anthropic","api":"https://gateway.test/anthropic/v1/messages","models":{"alias":{}}},
                 "conflict":{"npm":"@ai-sdk/google","api":"https://gateway.test/v1beta","models":{"gpt-6-conflict":{}}}}
                """));
            String gateway = "https://gateway.test/v1", gemini = "https://gateway.test/gemini/v1beta", model = "google/gemini-4-argon";
            assertEquals("chat", ModelsDevCatalog.protocol(gateway, "claude-x"));
            assertEquals("gemini", ModelsDevCatalog.protocol(gemini, model));
            assertEquals("anthropic", ModelsDevCatalog.protocol("https://gateway.test/anthropic/v1", "alias"));
            assertEquals("responses", ModelsDevCatalog.protocol(gateway, "response-alias"));
            assertNull(ModelsDevCatalog.protocol(gateway, "gpt-6-conflict"));
            assertNull(ModelsDevCatalog.protocol(gateway, "claude-other"));
            assertNull(ModelsDevCatalog.protocol(gateway, model));
            assertNull(ModelsDevCatalog.protocol("https://unlisted.test", model));
            assertEquals("chat", ModelProtocol.resolve("auto", "claude-x", gateway));
            assertEquals("gemini", ModelProtocol.resolve("auto", model, gemini));
            assertEquals("chat", ModelProtocol.resolve("auto", model, "https://unlisted.test"));
            assertEquals("responses", ModelProtocol.resolve("auto", "gpt-6-conflict", gateway));
            assertEquals("anthropic", ModelProtocol.resolve("anthropic", "response-alias", gateway));
        } finally {
            ModelsDevCatalog.publish(previous);
        }
    }

    @Test public void officialHostsOverrideConflictingCatalogAdapters() throws Exception {
        ModelsDevCatalog previous = ModelsDevCatalog.current();
        try {
            ModelsDevCatalog.publish(ModelsDevCatalog.parse("""
                {"google-native":{"npm":"@ai-sdk/openai-compatible","api":"https://generativelanguage.googleapis.com/v1beta",
                   "models":{"alias":{}}},
                 "google-openai":{"npm":"@ai-sdk/google","api":"https://generativelanguage.googleapis.com/v1beta/openai",
                   "models":{"alias":{}}},
                 "messages":{"npm":"@ai-sdk/openai-compatible","api":"https://api.anthropic.com/v1","models":{"alias":{}}}}
                """));
            String google = "https://generativelanguage.googleapis.com/v1beta", anthropic = "https://api.anthropic.com/v1";
            assertEquals("chat", ModelsDevCatalog.protocol(google, "alias"));
            assertEquals("gemini", ModelsDevCatalog.protocol(google + "/openai", "alias"));
            assertEquals("chat", ModelsDevCatalog.protocol(anthropic, "alias"));
            assertEquals("gemini", ModelProtocol.resolve("auto", "alias", google));
            assertEquals("chat", ModelProtocol.resolve("auto", "alias", google + "/openai"));
            assertEquals("anthropic", ModelProtocol.resolve("auto", "alias", anthropic));
        } finally {
            ModelsDevCatalog.publish(previous);
        }
    }

    @Test public void normalizesAnthropicMessagesUrl() {
        assertEquals("/responses", ModelProtocol.path("responses"));
        for (String prefix : new String[]{"https://api.anthropic.com", "https://proxy.example/anthropic"}) {
            for (String suffix : new String[]{"", "/v1", "/v1/messages", "/v1/messages/"}) {
                assertEquals(prefix + "/v1/messages",
                    ModelProtocol.url(Endpoint.validate(prefix + suffix), "anthropic"));
            }
        }
    }
    @Test public void buildsGeminiUrlsForRootAndVersionedBasesAndPreservesQualifiedModelPaths() {
        String root = "https://generativelanguage.googleapis.com";
        assertEquals(root + "/v1beta/models/gemini-4-neon:generateContent",
            ModelProtocol.url(Endpoint.validate(root), "gemini", "gemini-4-neon", false));
        assertEquals(root + "/v1beta/models/gemini-4-carbon:streamGenerateContent?alt=sse",
            ModelProtocol.url(Endpoint.validate(root + "/v1beta/"), "gemini", "models/gemini-4-carbon", true));
        assertEquals(root + "/v1/models/gemini-4-argon:generateContent",
            ModelProtocol.url(Endpoint.validate(root + "/v1"), "gemini", "gemini-4-argon", false));
        String gateway = "https://gateway.test/gemini/v1beta";
        assertEquals(gateway + "/google/gemini-4-argon:generateContent",
            ModelProtocol.url(gateway, "gemini", "google/gemini-4-argon", false));
        for (String model : new String[]{"", "..", "models/../gemini-4-neon", "gemini-4-neon?alt=sse", "bad model"})
            assertThrows(IllegalArgumentException.class, () -> ModelProtocol.url(root, "gemini", model, false));
    }

    @Test public void convertsVisionToolsResultsAndStructuredOutputWithoutChatOnlyParameters() throws Exception {
        JSONObject chat = new JSONObject("""
            {"model":"gpt-6.1-sol","temperature":0,"top_p":1,"max_tokens":8192,"stream":false,
             "messages":[{"role":"system","content":"instructions"},
              {"role":"user","content":[{"type":"text","text":"screen"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,fixture","detail":"high"}}]},
              {"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"phone_use","arguments":"{}"}}]},
              {"role":"tool","tool_call_id":"call_1","content":"done"}],
             "tools":[{"type":"function","function":{"name":"phone_use","parameters":{"type":"object","properties":{"action":{"type":"string"}}}}}],
             "tool_choice":"required","parallel_tool_calls":true}
            """);
        String original = chat.toString();
        JSONObject body = ModelProtocol.request(chat);
        assertFalse(body.has("messages")); assertFalse(body.has("temperature")); assertFalse(body.has("top_p"));
        assertFalse(body.has("max_tokens")); assertFalse(body.getBoolean("store"));
        assertEquals(8192, body.getInt("max_output_tokens"));
        assertFalse(body.getBoolean("parallel_tool_calls")); assertEquals("required", body.getString("tool_choice"));
        JSONArray input = body.getJSONArray("input");
        assertEquals("input_text", input.getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("type"));
        JSONObject image = input.getJSONObject(1).getJSONArray("content").getJSONObject(1);
        assertEquals("input_image", image.getString("type")); assertEquals("high", image.getString("detail"));
        assertEquals("data:image/jpeg;base64,fixture", image.getString("image_url"));
        assertEquals("function_call", input.getJSONObject(2).getString("type"));
        assertEquals("call_1", input.getJSONObject(2).getString("call_id"));
        assertEquals("function_call_output", input.getJSONObject(3).getString("type"));
        assertEquals("call_1", input.getJSONObject(3).getString("call_id"));
        JSONObject tool = body.getJSONArray("tools").getJSONObject(0);
        assertEquals("phone_use", tool.getString("name")); assertFalse(tool.has("function")); assertFalse(tool.getBoolean("strict"));
        assertEquals(original, chat.toString());
        JSONObject structured = new JSONObject("""
            {"model":"alias","messages":[{"role":"user","content":"classify"}],
             "response_format":{"type":"json_schema","json_schema":{"name":"decision","schema":{"type":"object"}}},
             "tools":[{"type":"function","function":{"name":"phone_use","parameters":{"type":"object"}}}],
             "tool_choice":{"type":"function","function":{"name":"phone_use"}},"reasoning_effort":"high"}
            """);
        JSONObject named = ModelProtocol.request(structured);
        assertEquals("phone_use", named.getJSONObject("tool_choice").getString("name"));
        assertEquals("high", named.getJSONObject("reasoning").getString("effort"));
        assertEquals("decision", named.getJSONObject("text").getJSONObject("format").getString("name"));
    }
    @Test public void parsesMixedOutputReplaysOpaqueReasoningAndPreservesUsage() throws Exception {
        JSONObject response = new JSONObject("""
            {"status":"completed","output":[{"id":"rs_1","type":"reasoning","summary":[],"encrypted_content":"opaque"},
              {"type":"message","role":"assistant","phase":"commentary","content":[{"type":"output_text","text":"observe"}]},
              {"type":"function_call","id":"fc_1","call_id":"call_1","name":"phone_use","arguments":"{}"}]}
            """);
        JSONObject message = ModelProtocol.message(response);
        assertEquals("observe", message.getString("content"));
        assertEquals("call_1", message.getJSONArray("tool_calls").getJSONObject(0).getString("id"));
        JSONObject next = ModelProtocol.request(new JSONObject().put("model", "gpt-6.1-sol")
            .put("messages", new JSONArray().put(message).put(new JSONObject().put("role", "tool").put("tool_call_id", "call_1").put("content", "done"))));
        JSONArray input = next.getJSONArray("input");
        assertEquals(4, input.length()); assertEquals("opaque", input.getJSONObject(0).getString("encrypted_content"));
        assertEquals("commentary", input.getJSONObject(1).getString("phase"));
        assertEquals("function_call", input.getJSONObject(2).getString("type"));
        assertEquals("function_call_output", input.getJSONObject(3).getString("type"));
        JSONObject usageResponse = new JSONObject("{\"usage\":{\"input_tokens\":100,\"output_tokens\":40,\"input_tokens_details\":{\"cached_tokens\":50},\"output_tokens_details\":{\"reasoning_tokens\":30}}}");
        JSONObject usage = ModelProtocol.usage(usageResponse);
        assertEquals(100, usage.getInt("prompt_tokens")); assertEquals(40, usage.getInt("completion_tokens"));
        assertEquals(140, usage.getInt("total_tokens"));
        assertEquals(50, usage.getJSONObject("prompt_tokens_details").getInt("cached_tokens"));
        assertEquals(30, usage.getJSONObject("completion_tokens_details").getInt("reasoning_tokens"));
    }
    @Test public void rejectsIncompleteFailedEmptyAndRefusedOutput() throws Exception {
        for (String json : new String[]{
            "{\"status\":\"incomplete\",\"output\":[{\"type\":\"function_call\",\"call_id\":\"c\",\"name\":\"phone_use\",\"arguments\":\"{}\"}]}",
            "{\"status\":\"failed\",\"output\":[]}", "{\"status\":\"completed\",\"output\":[]}",
            "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"refusal\",\"refusal\":\"no\"}]}]}"}) {
            try { ModelProtocol.message(new JSONObject(json)); fail("Accepted invalid output"); }
            catch (IllegalStateException expected) { }
        }
    }

}
