package com.voiceai.contact.domain.realtime.provider.groq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import java.util.Collections;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for GroqStreamingLlmProvider using an embedded HTTP server.
 * Tests the SSE streaming path, error handling, and model ID propagation.
 */
class GroqStreamingLlmProviderTest {

    private HttpServer mockServer;
    private int port;
    private GroqStreamingLlmProvider provider;
    private ObjectMapper objectMapper = new ObjectMapper();
    private volatile HttpHandler currentHandler;

    @BeforeEach
    void setUp() throws IOException {
        mockServer = HttpServer.create(new InetSocketAddress(0), 0);
        port = mockServer.getAddress().getPort();
        // Dynamic dispatch to allow per-test handlers
        mockServer.createContext("/openai/v1/chat/completions", exchange -> {
            if (currentHandler != null) {
                currentHandler.handle(exchange);
            }
        });
        mockServer.start();

        // Point the provider to our local mock
        provider = new GroqStreamingLlmProvider("test-api-key", objectMapper) {
            @Override
            protected String getBaseUrl() {
                return "http://localhost:" + port;
            }
        };
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) mockServer.stop(0);
    }

    @Test
    void testSuccessfulStreamingResponse() throws InterruptedException {
        currentHandler = exchange -> {
            byte[] sseBody = (
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\" World\"}}]}\n\n" +
                "data: [DONE]\n\n"
            ).getBytes();
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, sseBody.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(sseBody);
            } catch (IOException e) { /* ignore */ }
        };

        List<String> tokens = new ArrayList<>();
        AtomicReference<Boolean> completed = new AtomicReference<>(false);
        AtomicReference<Throwable> error = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        provider.setListener(new StreamingLlmProvider.LlmListener() {
            @Override public void onToken(String token) { tokens.add(token); }
            @Override public void onComplete() { completed.set(true); latch.countDown(); }
            @Override public void onError(Throwable t) { error.set(t); latch.countDown(); }
        });

        provider.streamChat(Collections.singletonList(new ChatMessage("user", "Hi")), new LlmConfig("groq/compound-mini", 0.7, "You are helpful."));
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for completion");

        assertNull(error.get(), "Expected no error but got: " + error.get());
        assertTrue(completed.get(), "Expected onComplete to be called");
        assertEquals(List.of("Hello", " World"), tokens, "Token sequence mismatch");
    }

    @Test
    void test404ExposesModelAndBody() throws InterruptedException {
        String errorBody = "{\"error\":{\"message\":\"The model `invalid-model` does not exist\",\"type\":\"invalid_request_error\",\"code\":\"model_not_found\"}}";
        currentHandler = exchange -> {
            byte[] body = errorBody.getBytes();
            exchange.sendResponseHeaders(404, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            } catch (IOException e) { /* ignore */ }
        };

        AtomicReference<Throwable> error = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        provider.setListener(new StreamingLlmProvider.LlmListener() {
            @Override public void onToken(String token) {}
            @Override public void onComplete() { latch.countDown(); }
            @Override public void onError(Throwable t) { error.set(t); latch.countDown(); }
        });

        provider.streamChat(Collections.singletonList(new ChatMessage("user", "Hi")), new LlmConfig("invalid-model", 0.7, "System prompt"));
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for error callback");

        assertNotNull(error.get(), "Expected an error to be reported");
        String msg = error.get().getMessage();
        assertTrue(msg.contains("404"), "Error message must contain status code: " + msg);
        assertTrue(msg.contains("invalid-model"), "Error message must contain model ID: " + msg);
        assertTrue(msg.contains("model_not_found"), "Error message must contain the Groq error body: " + msg);
    }

    @Test
    void test401ExposesBody() throws InterruptedException {
        String errorBody = "{\"error\":{\"message\":\"Invalid API Key\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}";
        currentHandler = exchange -> {
            byte[] body = errorBody.getBytes();
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            } catch (IOException e) { /* ignore */ }
        };

        AtomicReference<Throwable> error = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        provider.setListener(new StreamingLlmProvider.LlmListener() {
            @Override public void onToken(String token) {}
            @Override public void onComplete() { latch.countDown(); }
            @Override public void onError(Throwable t) { error.set(t); latch.countDown(); }
        });

        provider.streamChat(Collections.singletonList(new ChatMessage("user", "Hi")), new LlmConfig("groq/compound-mini", 0.7, "prompt"));
        assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for error callback");

        assertNotNull(error.get(), "Expected an error to be reported");
        assertTrue(error.get().getMessage().contains("401"), "Error must contain status code");
    }

    @Test
    void testMissingApiKeyReportsError() throws InterruptedException {
        // Provider with blank key
        GroqStreamingLlmProvider noKeyProvider = new GroqStreamingLlmProvider("", objectMapper);

        AtomicReference<Throwable> error = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        noKeyProvider.setListener(new StreamingLlmProvider.LlmListener() {
            @Override public void onToken(String token) {}
            @Override public void onComplete() { latch.countDown(); }
            @Override public void onError(Throwable t) { error.set(t); latch.countDown(); }
        });

        noKeyProvider.streamChat(Collections.singletonList(new ChatMessage("user", "Hi")), new LlmConfig("groq/compound-mini", 0.7, "prompt"));
        assertTrue(latch.await(1, TimeUnit.SECONDS), "Should fail fast");

        assertNotNull(error.get());
        assertTrue(error.get().getMessage().contains("API key"), "Should report API key missing");
    }
}
