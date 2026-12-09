package io.github.miaiplus;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class ModelHeadersTest {
    @After public void clearSessions() { ModelHeaders.clear(); }

    @Test public void sessionsFollowMessageIdentityAndIdentifiersStayOpaqueAndHeaderSafe() {
        String session = ModelHeaders.sessionForMessages(List.of("first-user"));
        assertEquals(session, ModelHeaders.sessionForMessages(List.of("first-user")));
        assertEquals(session, ModelHeaders.sessionForMessages(List.of("first-user", "assistant", "second-user")));
        assertEquals(session, ModelHeaders.sessionForMessages(List.of("second-user", "tool-call")));
        assertNotEquals(session, ModelHeaders.sessionForMessages(List.of("other-chat-user")));
        assertNotEquals(ModelHeaders.sessionForMessages(List.of()), ModelHeaders.sessionForMessages(List.of()));
        assertEquals(ModelHeaders.nativeSession(List.of(new Message("a", "SYSTEM"), new Message("b", "USER"))),
            ModelHeaders.nativeSession(List.of(new Message("c", "SYSTEM"), new Message("b", "USER"))));
        assertNotEquals(ModelHeaders.nativeSession(List.of(new Message("b", "USER"))),
            ModelHeaders.nativeSession(List.of(new Message("d", "USER"))));
        String id = ModelHeaders.identifier("run:private\r\nidentity");
        assertEquals(id, UUID.fromString(id).toString());
        assertEquals(id, ModelHeaders.identifier("run:private\r\nidentity"));
        assertNotEquals(id, ModelHeaders.identifier("run:another"));
    }

    @Test public void anthropicAuthenticationSupportsApiKeysAndExplicitBearerTokens() {
        assertEquals(Map.of("anthropic-version", "2023-06-01", "x-api-key", "fixture-key"),
            ModelHeaders.provider("anthropic", "fixture-key"));
        assertEquals(Map.of("anthropic-version", "2023-06-01", "Authorization", "Bearer fixture-token"),
            ModelHeaders.provider("anthropic", "Bearer fixture-token"));
        assertEquals(Map.of("anthropic-version", "2023-06-01"), ModelHeaders.provider("anthropic", ""));
        assertEquals(Map.of("Authorization", "Bearer fixture-key"), ModelHeaders.provider("chat", "fixture-key"));
    }

    @Test public void geminiAuthenticationUsesGoogleApiKeyUnlessAnExplicitBearerTokenIsGiven() {
        assertEquals(Map.of("x-goog-api-key", "fixture-key"), ModelHeaders.provider("gemini", "fixture-key"));
        assertEquals(Map.of("Authorization", "Bearer fixture-token"), ModelHeaders.provider("gemini", "Bearer fixture-token"));
        assertTrue(ModelHeaders.provider("gemini", "").isEmpty());
    }

    @Test public void modelRequestsSendStableTaskSessionAndProviderAuthentication() throws Exception {
        List<String> sessions = new ArrayList<>(), agents = new ArrayList<>(), paths = new ArrayList<>();
        List<Map<String, String>> requestHeaders = new ArrayList<>();
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (ServerSocket server = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(10000);
            var received = executor.submit(() -> {
                for (int request = 0; request < 4; request++) {
                    try (var socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                        String path = input.readLine().split(" ")[1];
                        Map<String, String> headers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                        String line;
                        while ((line = input.readLine()) != null && !line.isEmpty()) {
                            int colon = line.indexOf(':');
                            headers.put(line.substring(0, colon), line.substring(colon + 1).trim());
                        }
                        int length = Integer.parseInt(headers.get("Content-Length"));
                        for (int i = 0; i < length; i++) if (input.read() < 0) throw new java.io.EOFException();
                        sessions.add(headers.get(ModelHeaders.SESSION)); agents.add(headers.get("User-Agent")); paths.add(path);
                        requestHeaders.add(headers);
                        String response;
                        if (path.endsWith("/responses"))
                            response = "{\"id\":\"test\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}";
                        else if (path.endsWith(":generateContent"))
                            response = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"ok\"}]}}]}";
                        else response = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"}}]}";
                        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + bytes.length
                            + "\r\nConnection: close\r\nContent-Type: application/json\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                        socket.getOutputStream().write(bytes);
                    }
                }
                return null;
            });
            String endpoint = "http://127.0.0.1:" + server.getLocalPort() + "/v1";
            RunState run = new RunState("first-task", 1000);
            JSONArray messages = new JSONArray().put(ModelClient.message("user", "fixture"));
            for (String api : new String[]{"chat", "responses"}) {
                Config config = new Config(Map.of("endpoint", endpoint, "model", "fixture", "api", api));
                assertEquals("ok", ModelClient.complete(config, messages, null, run).getString("content"));
            }
            Config gemini = new Config(Map.of("endpoint", endpoint, "model", "gemini-4-neon", "apiKey", "gemini-key"));
            assertEquals("ok", ModelClient.complete(gemini, messages, null, run).getString("content"));
            ModelClient.complete(new Config(Map.of("endpoint", endpoint, "model", "fixture")),
                messages, null, new RunState("second-task", 1000));
            received.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(List.of("/v1/chat/completions", "/v1/responses", "/v1/models/gemini-4-neon:generateContent",
                "/v1/chat/completions"), paths);
            assertEquals(sessions.get(0), sessions.get(1));
            assertEquals(sessions.get(0), sessions.get(2));
            assertNotEquals(sessions.get(0), sessions.get(3));
            assertFalse(sessions.get(0).isBlank());
            assertFalse(sessions.get(0).contains("first-task"));
            assertEquals(java.util.Collections.nCopies(4, ModelHeaders.USER_AGENT), agents);
            assertEquals("gemini-key", requestHeaders.get(2).get("x-goog-api-key"));
            assertFalse(requestHeaders.get(2).containsKey("Authorization"));
        } finally { executor.shutdownNow(); }
    }

    public static final class Message {
        private final String id, role;
        Message(String id, String role) { this.id = id; this.role = role; }
        public String getId() { return id; }
        public String getRole() { return role; }
    }
}
