package com.voiceai.contact.domain.realtime.provider.openrouter;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;
import com.voiceai.contact.domain.realtime.provider.groq.GroqStreamingLlmProvider;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;

class OpenRouterStreamingLlmProviderTest {
    private static final String MODEL = "openai/gpt-4o";
    private static final String DONE = "data: [DONE]\n\n";
    private static final String MOCK_KEY = "mock-backend-key";
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private ExecutorService executor;
    private volatile HttpHandler responder;
    private OpenRouterStreamingLlmProvider provider;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newFixedThreadPool(2);
        server.setExecutor(executor);
        server.createContext("/api/v1/chat/completions", exchange -> {
            requests.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            try (exchange) {
                bodies.add(mapper.readTree(exchange.getRequestBody()));
                responder.handle(exchange);
            }
        });
        server.start();
        provider = provider(Duration.ofSeconds(5));
    }

    @AfterEach
    void tearDown() {
        provider.cancel();
        server.stop(0);
        executor.shutdownNow();
    }

    private OpenRouterStreamingLlmProvider provider(Duration timeout) {
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/";
        return new OpenRouterStreamingLlmProvider(
                new LlmProviderSettings("openrouter", MOCK_KEY, base, MODEL, ""), mapper, timeout);
    }

    @Test
    void requestsExactModelAndPreservesHistoryWhileOnlyAssistantContentReachesListener() throws Exception {
        responder = exchange -> write(exchange, 200, """
                : OPENROUTER PROCESSING

                data: {"choices":[{"delta":{"role":"assistant","content":""}}]}

                data: {"choices":[{"delta":{"content":" ","reasoning":"hidden"}}]}

                data: {"choices":[],"usage":{"completion_tokens":1}}

                data: {"choices":[{"delta":{"content":"नमस्ते"}}]}

                data: {"choices":[{"delta":{"content":" hello"},"finish_reason":"stop"}]}

                """ + DONE);
        Recording listener = new Recording();
        provider.setListener(listener);
        provider.streamChat(List.of(new ChatMessage("user", "Question"), new ChatMessage("assistant", "Answer"),
                new ChatMessage("user", "Follow up")), new LlmConfig(MODEL, 0.7, "System"));

        listener.await();
        assertEquals(1, listener.completions.get());
        assertNull(listener.error);
        assertEquals(List.of("नमस्ते", " hello"), listener.tokens);
        assertNotEquals(0L, listener.firstTokenNanos);
        assertEquals("Bearer " + MOCK_KEY, authorization.get());

        JsonNode body = bodies.get(0);
        assertEquals(MODEL, body.path("model").asText());
        assertTrue(body.path("stream").asBoolean());
        assertEquals(256, body.path("max_tokens").asInt());
        assertEquals(0.7, body.path("temperature").asDouble());
        assertFalse(body.path("provider").path("allow_fallbacks").asBoolean(true));
        assertEquals("openai", body.path("provider").path("only").path(0).asText());
        assertFalse(body.has("models"));
        List<String> roles = new ArrayList<>();
        body.path("messages").forEach(message -> roles.add(message.path("role").asText()));
        assertEquals(List.of("system", "user", "assistant", "user"), roles);
        assertEquals("Follow up", body.path("messages").path(3).path("content").asText());
    }

    @Test
    void completionCanStartTheConversationalRequestAfterClassification() throws Exception {
        responder = exchange -> {
            String text = requests.get() == 1 ? "CANCEL_CURRENT_REQUEST" : "What else can I help with?";
            write(exchange, 200, token(text) + DONE);
        };
        Recording answer = new Recording();
        Recording classifier = new Recording() {
            @Override
            public void onComplete() {
                provider.setListener(answer);
                provider.streamChat(List.of(new ChatMessage("user", "never mind")), new LlmConfig(MODEL, 0.7, "Assistant"));
                super.onComplete();
            }
        };
        provider.setListener(classifier);
        provider.streamChat(List.of(new ChatMessage("system", "Classifier prompt"), new ChatMessage("user", "never mind")),
                new LlmConfig(MODEL, 0.0, "", LlmConfig.Kind.CLASSIFIER, "sess", "turn-1"));
        answer.await();
        assertEquals(List.of("CANCEL_CURRENT_REQUEST"), classifier.tokens);
        assertEquals(List.of("What else can I help with?"), answer.tokens);
        assertEquals(1, answer.completions.get());
        JsonNode classification = bodies.get(0);
        assertEquals(0.0, classification.path("temperature").asDouble());
        assertEquals(64, classification.path("max_tokens").asInt());
        assertEquals(256, bodies.get(1).path("max_tokens").asInt());
        assertEquals("Classifier prompt", classification.path("messages").path(0).path("content").asText());
        assertEquals(2, classification.path("messages").size());
    }

    @Test
    void categorizesPaymentErrorWithoutRawProviderTextOrASubsequentBillableRequest() throws Exception {
        responder = exchange -> write(exchange, 402, """
                {"error":{"code":402,"message":"credit balance low; unsafe echo"}}
                """);
        Recording first = start();
        first.await();
        assertNotNull(first.error);
        assertTrue(first.error.getMessage().contains("credits"));
        assertFalse(first.error.getMessage().contains("unsafe echo"));

        Recording after = start();
        after.await();
        assertSame(first.error, after.error);
        assertEquals(1, requests.get());
    }

    @ParameterizedTest
    @CsvSource({
            "400, rejected the request",
            "401, credentials are invalid or unavailable",
            "403, access to this request",
            "404, endpoint is unavailable",
            "429, rate limit",
            "502, upstream provider failed"
    })
    void surfacesSafeMessagesForHttpFailures(int status, String expected) throws Exception {
        responder = exchange -> write(exchange, status, "{\"error\":{\"message\":\"provider-private-text\"}}");
        Recording listener = start();
        listener.await();
        assertTrue(listener.error.getMessage().contains(expected));
        assertEquals(status, apiError(listener).details().httpStatus());
        assertNull(apiError(listener).details().limitSource());
        assertFalse(listener.error.getMessage().contains("provider-private-text"));
        assertTrue(listener.tokens.isEmpty());
        assertEquals(0, listener.completions.get());
        assertEquals(1, requests.get());
    }

    @Test
    void surfacesMidstreamErrorsAndNeverSynthesizesTheirMessages() throws Exception {
        responder = exchange -> write(exchange, 200, token("partial") + """
                data: {"id":"gen-example","error":{"code":429,"message":"rate limit; private upstream detail","metadata":{"limit_source":"upstream_provider_shared_pool","provider_name":"OpenAI"}},"choices":[{"finish_reason":"error"}]}

                """ + DONE);
        Recording listener = start();
        listener.await();
        assertEquals(List.of("partial"), listener.tokens);
        assertEquals(0, listener.completions.get());
        assertEquals("OpenRouter rate limit reached. Try again later.", listener.error.getMessage());
        assertEquals(200, apiError(listener).details().httpStatus());
        assertEquals("429", apiError(listener).details().code());
        assertEquals("upstream_provider_shared_pool", apiError(listener).details().limitSource());
        assertEquals("OpenAI", apiError(listener).details().upstreamProvider());
        assertEquals("gen-example", apiError(listener).details().generationId());
    }

    @Test
    void malformedAndTruncatedStreamsFailOnceWithoutEmittingACompletion() throws Exception {
        responder = exchange -> write(exchange, 200, "data: {not-json}\n\n" + DONE);
        Recording malformed = start();
        malformed.await();
        assertEquals("Malformed SSE event.", apiError(malformed).details().sanitizedMessage());
        assertEquals(0, malformed.completions.get());

        responder = exchange -> write(exchange, 200, token("unfinished"));
        Recording truncated = start();
        truncated.await();
        assertEquals("SSE stream ended before completion.", apiError(truncated).details().sanitizedMessage());
        assertEquals(0, truncated.completions.get());
    }

    @Test
    void finishReasonWithoutDoneCompletesAStreamThatContainsText() throws Exception {
        responder = exchange -> write(exchange, 200, """
                data: {"choices":[{"delta":{"content":"hello"},"finish_reason":"stop"}]}

                """);
        Recording listener = start();
        listener.await();
        assertEquals(List.of("hello"), listener.tokens);
        assertNull(listener.error);
        assertEquals(1, listener.completions.get());
    }

    @Test
    void cancellationSuppressesStaleTokensAndTerminalCallbacks() throws Exception {
        CountDownLatch firstToken = new CountDownLatch(1);
        CountDownLatch resumeOldStream = new CountDownLatch(1);
        responder = exchange -> {
            if (requests.get() == 1) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                OutputStream out = exchange.getResponseBody();
                out.write(token("old first").getBytes(StandardCharsets.UTF_8));
                out.flush();
                awaitServer(resumeOldStream);
                out.write((token("old stale") + DONE).getBytes(StandardCharsets.UTF_8));
            } else {
                write(exchange, 200, token("new") + DONE);
            }
        };
        Recording old = new Recording() {
            @Override
            public void onToken(String token) {
                super.onToken(token);
                firstToken.countDown();
            }
        };
        provider.setListener(old);
        send();
        assertTrue(firstToken.await(3, TimeUnit.SECONDS));
        provider.cancel();
        Recording next = start();
        resumeOldStream.countDown();
        next.await();
        assertEquals(List.of("new"), next.tokens);
        assertEquals(List.of("old first"), old.tokens);
        assertNull(old.error);
        assertEquals(0, old.completions.get());
        assertEquals(2, requests.get());
    }

    @Test
    void deadlineAlsoAppliesAfterResponseHeaders() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        provider = provider(Duration.ofMillis(500));
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(": keepalive\n\n".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            awaitServer(release);
        };
        try {
            Recording listener = start();
            listener.await();
            assertEquals("Response timed out.", apiError(listener).details().sanitizedMessage());
            assertTrue(listener.tokens.isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test
    void missingTextIsAnErrorAndDoesNotStartTheFirstTokenClock() throws Exception {
        responder = exchange -> write(exchange, 200, "data: {\"choices\":[{\"delta\":{\"content\":null}}]}\n\n" + DONE);
        Recording listener = start();
        listener.await();
        assertTrue(listener.tokens.isEmpty());
        assertEquals(0L, listener.firstTokenNanos);
        assertEquals("No assistant text in stream.", apiError(listener).details().sanitizedMessage());
    }

    @Test
    void nonSelectedModelIsRejectedWithoutNetworkTraffic() throws Exception {
        Recording listener = new Recording();
        provider.setListener(listener);
        provider.streamChat(List.of(new ChatMessage("user", "Hello")), new LlmConfig("openrouter/auto", 0.7, "System"));
        listener.await();
        assertEquals("model", apiError(listener).categoryCode());
        assertTrue(apiError(listener).isTerminal());
        assertEquals(0, requests.get());
    }

    @Test
    void onlyTheSelectedProviderIsAnActiveBean() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withBean(ObjectMapper.class)
                .withUserConfiguration(LlmProviderSettings.class, OpenRouterStreamingLlmProvider.class,
                        GroqStreamingLlmProvider.class);
        context.withPropertyValues("llm.provider=openrouter", "GROQ_API_KEY=").run(app -> {
            assertNull(app.getStartupFailure());
            assertInstanceOf(OpenRouterStreamingLlmProvider.class, app.getBean(StreamingLlmProvider.class));
            assertTrue(app.getBeansOfType(GroqStreamingLlmProvider.class).isEmpty());
            assertNotSame(app.getBean(StreamingLlmProvider.class), app.getBean(StreamingLlmProvider.class));
        });
        context.withPropertyValues("llm.provider=groq", "OPENROUTER_BASE_URL=bad dormant configuration").run(app -> {
            assertNull(app.getStartupFailure());
            assertInstanceOf(GroqStreamingLlmProvider.class, app.getBean(StreamingLlmProvider.class));
        });
    }

    @Test
    void configuredBudgetsApplyToConversationAndGreetingWithoutChangingClassifierBudget() throws Exception {
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
        provider = new OpenRouterStreamingLlmProvider(
                new LlmProviderSettings("openrouter", MOCK_KEY, base, MODEL, "", 144, 48, 256), mapper);
        responder = exchange -> write(exchange, 200, token("Content") + DONE);
        start().await();
        for (LlmConfig.Kind kind : List.of(LlmConfig.Kind.GREETING, LlmConfig.Kind.CLASSIFIER)) {
            Recording listener = new Recording();
            provider.setListener(listener);
            provider.streamChat(List.of(new ChatMessage("user", "Hello")),
                    new LlmConfig(MODEL, 0.0, "System", kind, "session", "turn"));
            listener.await();
            assertNull(listener.error);
        }
        assertEquals(List.of(144, 144, 48), bodies.stream().map(body -> body.path("max_tokens").asInt()).toList());
    }

    @Test
    void lengthCompletesImmediatelyAndNeverIssuesAContinuation() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            String frame = "data: {\"choices\":[{\"delta\":{\"content\":\"short\"},\"finish_reason\":\"length\"}]}\n\n";
            exchange.getResponseBody().write(frame.getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            awaitServer(release);
        };
        try {
            Recording listener = start();
            assertTrue(listener.terminal.await(2, TimeUnit.SECONDS), "No DONE or EOF is required for length");
            assertEquals("length", listener.finishReason);
            assertEquals(List.of("short"), listener.tokens);
            assertEquals(1, listener.completions.get());
            assertNull(listener.error);
            assertEquals(1, requests.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void preservesQuotaDetailsAndRedactsSecretsInUpstreamFields() throws Exception {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "12");
            exchange.getResponseHeaders().set("X-Request-Id", "req-test");
            write(exchange, 402, """
                    {"id":"gen-credit","error":{"code":402,
                    "message":"Requested up to 256 tokens, but can only afford 8. Do not echo mock-backend-key",
                    "metadata":{"limit_source":"openrouter_key_limit","reason":"budget_exhausted",
                    "provider_name":"mock-backend-key","raw":"my conversation must never be logged"}}}
                    """);
        };
        Recording listener = start();
        listener.await();
        OpenRouterApiException error = apiError(listener);
        assertEquals("credits", error.categoryCode());
        assertTrue(error.isTerminal());
        assertEquals("openrouter_key_limit", error.details().limitSource());
        assertEquals("budget_exhausted", error.details().reason());
        assertEquals("req-test", error.details().requestId());
        assertEquals("gen-credit", error.details().generationId());
        assertEquals("12", error.details().retryAfter());
        assertEquals("Requested up to 256 output tokens; affordable output tokens 8.", error.details().sanitizedMessage());
        assertNull(error.details().upstreamProvider());
        assertFalse(error.details().toString().contains(MOCK_KEY));
        assertFalse(error.details().toString().contains("my conversation"));
    }

    @Test
    void transientReservationFailureAllowsAnotherUserRequestWithNoAutomaticRetry() throws Exception {
        responder = exchange -> {
            if (requests.get() == 1) {
                write(exchange, 402, """
                        {"error":{"code":402,"metadata":{"limit_source":"openrouter_in_flight_budget",
                        "reason":{"private":"unexpected object"}}}}
                        """);
            } else {
                write(exchange, 200, token("Next answer") + DONE);
            }
        };
        Recording initial = start();
        initial.await();
        OpenRouterApiException failure = apiError(initial);
        assertEquals("rate_limit", failure.categoryCode());
        assertFalse(failure.isTerminal());
        assertNull(failure.details().reason());
        assertEquals(1, requests.get());
        Recording next = start();
        next.await();
        assertEquals(List.of("Next answer"), next.tokens);
        assertNull(next.error);
        assertEquals(2, requests.get());
    }

    @Test
    void bootOverridesBudgetsAndRejectsOutOfRangeValues() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withPropertyValues("llm.provider=openrouter")
                .withUserConfiguration(LlmProviderSettings.class);
        context.withPropertyValues("OPENROUTER_MAX_TOKENS=192", "OPENROUTER_CLASSIFIER_MAX_TOKENS=40",
                "OPENROUTER_LEGACY_MAX_TOKENS=320").run(app -> {
            LlmProviderSettings settings = app.getBean(LlmProviderSettings.class);
            assertEquals(192, settings.maxTokens(LlmConfig.Kind.CONVERSATION));
            assertEquals(40, settings.maxTokens(LlmConfig.Kind.CLASSIFIER));
            assertEquals(320, settings.maxTokens(LlmConfig.Kind.LEGACY));
        });
        context.withPropertyValues("OPENROUTER_MAX_TOKENS=0").run(app -> assertNotNull(app.getStartupFailure()));
        context.withPropertyValues("OPENROUTER_CLASSIFIER_MAX_TOKENS=5000").run(app -> assertNotNull(app.getStartupFailure()));
        context.withPropertyValues("OPENROUTER_LEGACY_MAX_TOKENS=9").run(app -> assertNotNull(app.getStartupFailure()));
    }

    private static OpenRouterApiException apiError(Recording listener) {
        return assertInstanceOf(OpenRouterApiException.class, listener.error);
    }

    private Recording start() {
        Recording listener = new Recording();
        provider.setListener(listener);
        send();
        return listener;
    }

    private void send() {
        provider.streamChat(List.of(new ChatMessage("user", "Hello")), new LlmConfig(MODEL, 0.7, "System"));
    }

    private static String token(String text) {
        return "data: {\"choices\":[{\"delta\":{\"content\":\"" + text + "\"}}]}\n\n";
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", status == 200 ? "text/event-stream" : "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void awaitServer(CountDownLatch latch) {
        try {
            latch.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static class Recording implements StreamingLlmProvider.LlmListener {
        final List<String> tokens = new CopyOnWriteArrayList<>();
        final AtomicInteger completions = new AtomicInteger();
        final CountDownLatch terminal = new CountDownLatch(1);
        volatile Throwable error;
        volatile long firstTokenNanos;
        volatile String finishReason;

        @Override
        public void onToken(String token) {
            if (tokens.isEmpty()) {
                firstTokenNanos = System.nanoTime();
            }
            tokens.add(token);
        }

        @Override
        public void onComplete(String finishReason) {
            this.finishReason = finishReason;
            onComplete();
        }

        @Override
        public void onComplete() {
            completions.incrementAndGet();
            terminal.countDown();
        }

        @Override
        public void onError(Throwable error) {
            this.error = error;
            terminal.countDown();
        }

        void await() throws InterruptedException {
            assertTrue(terminal.await(4, TimeUnit.SECONDS), "Expected a terminal callback");
        }
    }
}
