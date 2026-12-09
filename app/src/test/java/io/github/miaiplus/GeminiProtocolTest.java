package io.github.miaiplus;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class GeminiProtocolTest {
    @Test public void combinesInstructionsAndTurnsAndKeepsParallelFunctionResponsesTogether() throws Exception {
        JSONObject chat = new JSONObject("""
            {"temperature":0,"top_p":1,"max_tokens":8192,"messages":[
              {"role":"system","content":"system instructions"},
              {"role":"developer","content":"tool instructions"},
              {"role":"user","content":"inspect"},
              {"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,YQ=="}}]},
              {"role":"assistant","content":"checking"},
              {"role":"assistant","tool_calls":[
                {"id":"wire-1","type":"function","function":{"name":"lookup","arguments":"{\\"page\\":1}"}},
                {"id":"gemini_call_fixture_1","type":"function","function":{"name":"capture","arguments":"{}"}}]},
              {"role":"tool","tool_call_id":"wire-1","content":"found"},
              {"role":"tool","tool_call_id":"gemini_call_fixture_1","content":[{"type":"text","text":"captured"},
                {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,Yg=="}}]}]}
            """);
        JSONObject body = GeminiProtocol.request(chat);
        JSONArray instructions = body.getJSONObject("systemInstruction").getJSONArray("parts");
        assertEquals(2, instructions.length());
        assertEquals("system instructions", instructions.getJSONObject(0).getString("text"));
        assertEquals("tool instructions", instructions.getJSONObject(1).getString("text"));
        assertFalse(body.has("generationConfig"));

        JSONArray turns = body.getJSONArray("contents");
        assertEquals(3, turns.length());
        JSONArray user = turn(turns, 0, "user");
        assertEquals("inspect", user.getJSONObject(0).getString("text"));
        assertImage(user.getJSONObject(1), "image/png", "YQ==");
        JSONArray model = turn(turns, 1, "model");
        assertEquals("checking", model.getJSONObject(0).getString("text"));
        JSONObject first = model.getJSONObject(1), second = model.getJSONObject(2);
        assertEquals("skip_thought_signature_validator", first.getString("thoughtSignature"));
        assertFalse(second.has("thoughtSignature"));
        JSONObject call = first.getJSONObject("functionCall");
        assertEquals("wire-1", call.getString("id"));
        assertEquals("lookup", call.getString("name"));
        assertEquals(1, call.getJSONObject("args").getInt("page"));
        assertFalse(second.getJSONObject("functionCall").has("id"));

        JSONArray results = turn(turns, 2, "user");
        assertEquals(2, results.length());
        JSONObject lookup = results.getJSONObject(0).getJSONObject("functionResponse");
        assertEquals("lookup", lookup.getString("name"));
        assertEquals("wire-1", lookup.getString("id"));
        assertEquals("found", lookup.getJSONObject("response").getString("output"));
        JSONObject capture = results.getJSONObject(1).getJSONObject("functionResponse");
        assertEquals("capture", capture.getString("name"));
        assertFalse(capture.has("id"));
        assertEquals("captured", capture.getJSONObject("response").getString("output"));
        assertImage(capture.getJSONArray("parts").getJSONObject(0), "image/jpeg", "Yg==");
    }

    @Test public void keepsOriginalPartsForReplayAndExposesOnlyVisibleTextAndCalls() throws Exception {
        JSONObject response = new JSONObject("""
            {"responseId":"fixture","candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
              {"text":"private thought","thought":true,"thoughtSignature":"thought-fixture"},
              {"text":"checking"},
              {"functionCall":{"name":"lookup","args":{"page":1},"id":"wire-1"},"thoughtSignature":"call-fixture"},
              {"functionCall":{"name":"capture"}}]}}],
             "usageMetadata":{"promptTokenCount":30,"toolUsePromptTokenCount":5,"candidatesTokenCount":7,
              "thoughtsTokenCount":3,"cachedContentTokenCount":20,"totalTokenCount":45}}
            """);
        JSONObject message = GeminiProtocol.message(response);
        assertEquals("assistant", message.getString("role"));
        assertEquals("checking", message.getString("content"));
        JSONArray calls = message.getJSONArray("tool_calls");
        assertEquals(2, calls.length());
        assertEquals("wire-1", calls.getJSONObject(0).getString("id"));
        assertEquals("gemini_call_fixture_1", calls.getJSONObject(1).getString("id"));
        JSONObject function = calls.getJSONObject(0).getJSONObject("function");
        assertEquals("lookup", function.getString("name"));
        assertEquals(1, new JSONObject(function.getString("arguments")).getInt("page"));

        String original = response.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").toString();
        assertEquals(original, message.getJSONArray("_gemini_parts").toString());
        JSONObject next = GeminiProtocol.request(new JSONObject().put("messages", new JSONArray()
            .put(new JSONObject().put("role", "user").put("content", "inspect"))
            .put(message.put("content", "do not reconstruct from translated text"))
            .put(new JSONObject().put("role", "tool").put("tool_call_id", "wire-1").put("content", "found"))
            .put(new JSONObject().put("role", "tool").put("tool_call_id", "gemini_call_fixture_1").put("content", "captured"))));
        assertEquals(original, turn(next.getJSONArray("contents"), 1, "model").toString());

        JSONObject completion = GeminiProtocol.completion(response);
        assertEquals("fixture", completion.getString("id"));
        JSONObject choice = completion.getJSONArray("choices").getJSONObject(0);
        assertEquals("tool_calls", choice.getString("finish_reason"));
        assertFalse(choice.getJSONObject("message").has("_gemini_parts"));
        assertEquals("checking", choice.getJSONObject("message").getString("content"));
        JSONObject usage = completion.getJSONObject("usage");
        assertEquals(35, usage.getInt("prompt_tokens"));
        assertEquals(10, usage.getInt("completion_tokens"));
        assertEquals(45, usage.getInt("total_tokens"));
        assertEquals(20, usage.getJSONObject("prompt_tokens_details").getInt("cached_tokens"));
        assertEquals(3, usage.getJSONObject("completion_tokens_details").getInt("reasoning_tokens"));
    }

    @Test public void convertsFunctionDeclarationsChoicesAndStructuredOutput() throws Exception {
        JSONObject chat = new JSONObject("""
            {"messages":[{"role":"user","content":"classify"}],
             "tools":[{"type":"function","function":{"name":"lookup","description":"Find a page",
              "parameters":{"type":"object","properties":{"page":{"type":"integer"}}}}}],
             "response_format":{"type":"json_schema","json_schema":{"name":"decision","schema":{"type":"object"}}}}
            """);
        JSONObject body = GeminiProtocol.request(chat);
        JSONObject tool = body.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0);
        assertEquals("lookup", tool.getString("name"));
        assertEquals("Find a page", tool.getString("description"));
        assertEquals("integer", tool.getJSONObject("parametersJsonSchema").getJSONObject("properties")
            .getJSONObject("page").getString("type"));
        JSONObject generation = body.getJSONObject("generationConfig");
        assertEquals("application/json", generation.getString("responseMimeType"));
        assertEquals("object", generation.getJSONObject("responseJsonSchema").getString("type"));
        assertEquals("AUTO", callingConfig(body).getString("mode"));

        for (String[] choice : new String[][]{{"auto", "AUTO"}, {"required", "ANY"}, {"none", "NONE"}})
            assertEquals(choice[1], callingConfig(GeminiProtocol.request(chat.put("tool_choice", choice[0]))).getString("mode"));
        chat.put("tool_choice", new JSONObject("""
            {"type":"function","function":{"name":"lookup"}}
            """));
        JSONObject named = callingConfig(GeminiProtocol.request(chat));
        assertEquals("ANY", named.getString("mode"));
        assertEquals("lookup", named.getJSONArray("allowedFunctionNames").getString(0));

        JSONObject format = new JSONObject().put("type", "json_object");
        body = GeminiProtocol.request(chat.put("response_format", format));
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"));
        assertFalse(body.getJSONObject("generationConfig").has("responseJsonSchema"));
        assertFalse(GeminiProtocol.request(chat.put("response_format", format.put("type", "text"))).has("generationConfig"));
    }

    @Test public void rejectsRemoteImageUrls() throws Exception {
        JSONObject chat = new JSONObject("""
            {"messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"https://example.test/screen.png"}}]}]}
            """);
        assertThrows(IllegalArgumentException.class, () -> GeminiProtocol.request(chat));
    }

    @Test public void rejectsBlockedOrIncompleteResultsEvenWhenTheyHaveToolCalls() throws Exception {
        JSONObject response = new JSONObject("""
            {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"functionCall":{"name":"lookup"}}]}}]}
            """);
        assertThrows(IllegalStateException.class, () -> GeminiProtocol.message(response));
        response.getJSONArray("candidates").getJSONObject(0).put("finishReason", "STOP");
        response.put("promptFeedback", new JSONObject().put("blockReason", "SAFETY"));
        assertThrows(IllegalStateException.class, () -> GeminiProtocol.message(response));
    }

    private static JSONArray turn(JSONArray turns, int index, String role) throws Exception {
        JSONObject turn = turns.getJSONObject(index);
        assertEquals(role, turn.getString("role"));
        return turn.getJSONArray("parts");
    }

    private static JSONObject callingConfig(JSONObject body) throws Exception {
        return body.getJSONObject("toolConfig").getJSONObject("functionCallingConfig");
    }

    private static void assertImage(JSONObject part, String mime, String base64) throws Exception {
        JSONObject image = part.getJSONObject("inlineData");
        assertEquals(mime, image.getString("mimeType"));
        assertEquals(base64, image.getString("data"));
    }
}
