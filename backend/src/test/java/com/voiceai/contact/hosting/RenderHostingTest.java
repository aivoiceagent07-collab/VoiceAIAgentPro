package com.voiceai.contact.hosting;

import com.voiceai.contact.domain.agent.service.AgentMapperService;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntime;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeFactory;
import com.voiceai.contact.domain.voice.client.SarvamClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles({"render", "restricted"})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "PROTOTYPE_PUBLIC_ORIGIN=https://prototype.test",
        "PROTOTYPE_DB_URL=jdbc:h2:mem:render",
        "PROTOTYPE_DB_USER=sa",
        "PROTOTYPE_DB_PASSWORD=fixture",
        "spring.flyway.enabled=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "OPENROUTER_API_KEY=integration-fixture",
        "SARVAM_API_KEY=integration-fixture",
        "metrics.csv.path=${java.io.tmpdir}/voiceai-render-test-metrics.csv"
})
class RenderHostingTest {
    private static final String ORIGIN = "https://prototype.test";
    private static final String LOGIN = "/private-access/login";
    private static final String LOGOUT = "/private-access/logout";
    private static final String FORM = "password=integration-fixture";
    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort int port;
    @MockitoBean AgentRuntimeFactory runtimeFactory;
    @MockitoBean AgentMapperService agentMapper;
    @MockitoBean SarvamClient legacySarvam;

    @DynamicPropertySource
    static void fixture(DynamicPropertyRegistry properties) throws Exception {
        byte[] salt = new byte[16];
        byte[] digest = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec("integration-fixture".toCharArray(), salt, 600_000, 256)).getEncoded();
        properties.add("PROTOTYPE_ACCESS_PASSWORD_HASH", () -> "pbkdf2-sha256:"
                + Base64.getEncoder().encodeToString(salt) + ":" + Base64.getEncoder().encodeToString(digest));
    }

    @Test
    void renderProtectsRestStaticAssetsAndWebSocketThroughLogout() throws Exception {
        var health = request("GET", "/healthz", null, null, null);
        assertEquals(200, health.statusCode());
        assertTrue(health.body().isEmpty());
        assertEquals(303, request("GET", "/workspace", null, null, null).statusCode());
        for (String path : new String[]{"/api/agents", "/api/features", "/audio-worklet-processor.js", "/assets/test.js"}) {
            assertEquals(401, request("GET", path, null, null, null).statusCode(), path);
        }
        assertEquals(401, request("POST", "/api/voice", ORIGIN, null, "").statusCode());
        assertUpgradeDenied(ORIGIN, null, 401);
        assertUpgradeDenied("https://foreign.test", null, 403);
        verifyNoInteractions(runtimeFactory, agentMapper, legacySarvam);

        assertEquals(403, request("POST", LOGIN, null, null, FORM).statusCode());
        assertEquals(403, request("POST", LOGIN, "null", null, FORM).statusCode());
        assertEquals(400, request("POST", LOGIN + "?unexpected", ORIGIN, null, FORM).statusCode());
        assertEquals(401, request("POST", LOGIN, ORIGIN, null, "password=incorrect").statusCode());

        var signedIn = request("POST", LOGIN, ORIGIN, null, FORM);
        assertEquals(303, signedIn.statusCode());
        String header = signedIn.headers().firstValue("Set-Cookie").orElseThrow();
        for (String required : new String[]{"__Host-voiceai=", "Path=/", "Secure", "HttpOnly", "SameSite=Strict"}) {
            assertTrue(header.contains(required), required);
        }
        assertFalse(header.contains("Domain="));
        String cookie = header.split(";", 2)[0];
        assertEquals(200, request("GET", "/api/agents", null, cookie, null).statusCode());
        assertEquals(403, request("POST", "/api/agents", "https://foreign.test", cookie, "").statusCode());
        assertEquals(404, request("POST", "/api/voice", ORIGIN, cookie, "").statusCode());
        assertUpgradeDenied("null", cookie, 403);
        assertUpgradeDenied(null, cookie, 403);

        UUID agent = UUID.randomUUID();
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(agentMapper.getRuntimeConfig(agent)).thenReturn(mock(AgentRuntimeConfig.class));
        when(runtimeFactory.createRuntime()).thenReturn(runtime);

        CompletableFuture<String> started = new CompletableFuture<>();
        CompletableFuture<Integer> closed = new CompletableFuture<>();
        WebSocket ws = connect(ORIGIN, cookie, new WebSocket.Listener() {
            @Override
            public java.util.concurrent.CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                if (data.toString().contains("session.started")) started.complete(data.toString());
                socket.request(1);
                return null;
            }

            @Override
            public java.util.concurrent.CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
                closed.complete(code);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"event\":\"session.start\",\"agentId\":\"" + agent + "\"}", true).get(5, TimeUnit.SECONDS);
        assertTrue(started.get(5, TimeUnit.SECONDS).contains(agent.toString()));
        assertEquals(403, request("POST", LOGOUT, "https://foreign.test", cookie, "").statusCode());
        assertFalse(closed.isDone());
        assertEquals(303, request("POST", LOGOUT, ORIGIN, cookie, "").statusCode());
        assertEquals(1000, closed.get(5, TimeUnit.SECONDS));
        verify(runtime).onSessionClosed();
        verifyNoInteractions(legacySarvam);
        assertEquals(401, request("GET", "/api/agents", null, cookie, null).statusCode());
        assertUpgradeDenied(ORIGIN, cookie, 401);

        assertEquals(401, request("POST", LOGIN, ORIGIN, null, "password=incorrect").statusCode());
        assertEquals(401, request("POST", LOGIN, ORIGIN, null, "password=incorrect").statusCode());
        assertEquals(429, request("POST", LOGIN, ORIGIN, null, FORM).statusCode());
    }

    private HttpResponse<String> request(String method, String path, String origin, String cookie, String body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (origin != null) request.header("Origin", origin);
        if (cookie != null) request.header("Cookie", cookie);
        if (body != null) request.header("Content-Type", "application/x-www-form-urlencoded");
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<WebSocket> connect(String origin, String cookie, WebSocket.Listener listener) {
        var builder = client.newWebSocketBuilder();
        if (origin != null) builder.header("Origin", origin);
        if (cookie != null) builder.header("Cookie", cookie);
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/voice"), listener);
    }

    private void assertUpgradeDenied(String origin, String cookie, int status) {
        var error = assertThrows(ExecutionException.class, () -> connect(origin, cookie, new WebSocket.Listener() {})
                .get(5, TimeUnit.SECONDS));
        assertEquals(status, assertInstanceOf(WebSocketHandshakeException.class, error.getCause())
                .getResponse().statusCode());
    }
}
