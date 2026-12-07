package com.voiceai.contact.domain.realtime.provider.openrouter;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import com.voiceai.contact.domain.realtime.provider.openrouter.OpenRouterApiException.Category;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

@Component
@Scope("prototype")
@ConditionalOnProperty(name = "llm.provider", havingValue = "openrouter", matchIfMissing = true)
public class OpenRouterStreamingLlmProvider implements StreamingLlmProvider {
    private static final Logger log = LoggerFactory.getLogger(OpenRouterStreamingLlmProvider.class);
    private static final int MAX_EVENT_LENGTH = 256 * 1024;
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final LlmProviderSettings settings;
    private final ObjectMapper mapper;
    private final Duration timeout;

    // The runtime obtains one prototype per session. Serialize callbacks with cancellation
    // so a superseded request cannot publish a token or terminal event to that session.
    private LlmListener listener;
    private Call current;
    private OpenRouterApiException terminalError;

    @Autowired
    public OpenRouterStreamingLlmProvider(LlmProviderSettings settings, ObjectMapper mapper) {
        this(settings, mapper, Duration.ofSeconds(45));
    }

    OpenRouterStreamingLlmProvider(LlmProviderSettings settings, ObjectMapper mapper, Duration timeout) {
        this.settings = settings;
        this.mapper = mapper;
        this.timeout = timeout;
    }

    @Override
    public synchronized void setListener(LlmListener listener) {
        this.listener = listener;
    }

    @Override
    public synchronized void streamChat(List<ChatMessage> messages, LlmConfig config) {
        cancel();
        if (terminalError != null) {
            if (listener != null) listener.onError(terminalError);
            return;
        }
        Call call = new Call(listener, config);
        current = call;
        if (!settings.hasKey()) {
            finish(call, call.failure(Category.AUTHENTICATION, true, "Backend API key is missing."));
            return;
        }
        if (!settings.defaultModel().equals(config.model())) {
            finish(call, call.failure(Category.MODEL, true, "Agent model differs from configured OpenRouter model."));
            return;
        }

        try {
            HttpRequest request = HttpRequest.newBuilder(settings.chatEndpoint())
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + settings.apiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload(messages, config))))
                    .build();
            call.startedNanos = System.nanoTime();
            log.info("OpenRouter request requestType={} model={} maxTokens={}", config.kind(), config.model(), call.maxTokens);
            call.request = HTTP_CLIENT.sendAsync(request, response -> {
                call.captureHeaders(response);
                return response.statusCode() == 200
                        ? HttpResponse.BodySubscribers.fromLineSubscriber(call)
                        : HttpResponse.BodySubscribers.mapping(HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8),
                                body -> handleHttpError(call, response.statusCode(), body));
            });
            call.request.whenComplete((response, failure) -> {
                if (failure != null) {
                    finish(call, call.failure(Category.UNAVAILABLE, false, "Connection failed or was interrupted."));
                }
            });
            // Request timeout alone can stop at the headers for streaming bodies.
            call.deadline.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).exceptionallyAsync(failure -> {
                if (failure instanceof TimeoutException) {
                    finish(call, call.failure(Category.UNAVAILABLE, false, "Response timed out."));
                }
                return null;
            });
        } catch (IllegalArgumentException | JsonProcessingException failure) {
            finish(call, call.failure(Category.INVALID_REQUEST, true, "Request construction failed."));
        }
    }

    private ObjectNode payload(List<ChatMessage> messages, LlmConfig config) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", config.model());
        body.put("stream", true);
        body.put("max_tokens", settings.maxTokens(config.kind()));
        body.put("temperature", config.temperature());
        body.set("provider", mapper.valueToTree(settings.routing()));
        ArrayNode history = body.putArray("messages");
        if (config.systemPrompt() != null && !config.systemPrompt().isBlank()) {
            history.addObject().put("role", "system").put("content", config.systemPrompt());
        }
        for (ChatMessage message : messages) {
            history.addObject().put("role", message.getRole()).put("content", message.getContent());
        }
        return body;
    }

    private Void handleHttpError(Call call, int status, String body) {
        JsonNode error = mapper.missingNode();
        try {
            JsonNode json = mapper.readTree(body);
            if (json != null) {
                error = json;
            }
        } catch (JsonProcessingException ignored) {
            // HTTP errors such as gateway failures can have non-JSON bodies.
        }
        finish(call, call.upstreamError(status, error));
        return null;
    }

    @Override
    public synchronized void cancel() {
        if (current != null) {
            release(current);
        }
    }

    private synchronized void finish(Call call, OpenRouterApiException error) {
        if (current != call) {
            return;
        }
        if (error != null && error.isTerminal()) {
            terminalError = error;
        }
        release(call);
        if (error != null) {
            error.log(log, call.config, call.maxTokens, settings.apiKey());
            if (call.listener != null) call.listener.onError(error);
            return;
        }
        log.info("OpenRouter completed requestType={} model={} maxTokens={} finishReason={} firstContentMs={} "
                        + "promptTokens={} completionTokens={} costUsd={}",
                call.config.kind(), call.config.model(), call.maxTokens, call.finishReason,
                TimeUnit.NANOSECONDS.toMillis(call.firstContentNanos - call.startedNanos),
                call.promptTokens, call.completionTokens, call.cost);
        if (call.listener != null) call.listener.onComplete(call.finishReason, call.completionTokens);
    }

    private void release(Call call) {
        current = null;
        call.deadline.complete(null);
        if (call.subscription != null) {
            call.subscription.cancel();
        }
        if (call.request != null) {
            call.request.cancel(true);
        }
    }

    private void handleEvent(Call call, String data) {
        if ("[DONE]".equals(data.strip())) {
            finishStream(call);
            return;
        }
        JsonNode event;
        try {
            event = mapper.readTree(data);
        } catch (JsonProcessingException ignored) {
            finish(call, call.failure(Category.UNKNOWN, false, "Malformed SSE event."));
            return;
        }
        if (event == null || !event.isObject()) {
            finish(call, call.failure(Category.UNKNOWN, false, "Malformed SSE event."));
            return;
        }
        call.generationId = event.path("id").asText(call.generationId);
        call.upstreamProvider = event.path("provider").asText(call.upstreamProvider);
        if (event.hasNonNull("error")) {
            finish(call, call.upstreamError(200, event));
            return;
        }
        JsonNode usage = event.path("usage");
        if (usage.isObject()) {
            call.promptTokens = usage.path("prompt_tokens").canConvertToInt() ? usage.path("prompt_tokens").asInt() : null;
            call.completionTokens = usage.path("completion_tokens").canConvertToInt() ? usage.path("completion_tokens").asInt() : null;
            call.cost = usage.path("cost").isNumber() ? usage.path("cost").asDouble() : null;
        }
        JsonNode choice = event.path("choices").path(0);
        String reason = choice.path("finish_reason").asText("");
        if (!reason.isEmpty() && !"stop".equals(reason) && !"length".equals(reason)) {
            finish(call, call.failure(Category.UNKNOWN, false, "Unexpected SSE finish reason."));
            return;
        }
        if (!reason.isEmpty()) call.finishReason = reason;
        String text = choice.path("delta").path("content").textValue();
        if (text != null && !text.isEmpty() && (call.hasContent || !text.isBlank())) {
            if (!call.hasContent) call.firstContentNanos = System.nanoTime();
            call.hasContent = true;
            if (call.listener != null) {
                call.listener.onToken(text);
            }
        }
        if ("length".equals(reason)) finishStream(call);
    }

    private void finishStream(Call call) {
        finish(call, call.hasContent ? null
                : call.failure(Category.UNKNOWN, false, "No assistant text in stream."));
    }

    private final class Call implements Flow.Subscriber<String> {
        private final LlmListener listener;
        private final LlmConfig config;
        private final int maxTokens;
        private final CompletableFuture<Void> deadline = new CompletableFuture<>();
        private final StringBuilder data = new StringBuilder();
        private CompletableFuture<HttpResponse<Void>> request;
        private Flow.Subscription subscription;
        private boolean hasContent;
        private String finishReason = "unknown";
        private long startedNanos;
        private long firstContentNanos;
        private Integer promptTokens;
        private Integer completionTokens;
        private Double cost;
        private volatile Integer httpStatus;
        private volatile String requestId;
        private volatile String generationId;
        private volatile String upstreamProvider;
        private volatile String retryAfter;

        private Call(LlmListener listener, LlmConfig config) {
            this.listener = listener;
            this.config = config;
            this.maxTokens = settings.maxTokens(config.kind());
        }

        private void captureHeaders(HttpResponse.ResponseInfo response) {
            httpStatus = response.statusCode();
            requestId = response.headers().firstValue("x-request-id").orElse(null);
            generationId = response.headers().firstValue("x-generation-id").orElse(null);
            retryAfter = response.headers().firstValue("retry-after").orElse(null);
        }

        private OpenRouterApiException upstreamError(int status, JsonNode response) {
            return OpenRouterApiException.fromError(status, response, requestId, generationId,
                    upstreamProvider, retryAfter, settings.apiKey());
        }

        private OpenRouterApiException failure(Category category, boolean terminal, String diagnostic) {
            return OpenRouterApiException.local(category, terminal, diagnostic, httpStatus, requestId,
                    generationId, upstreamProvider, retryAfter, settings.apiKey());
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            synchronized (OpenRouterStreamingLlmProvider.this) {
                if (current != this) {
                    subscription.cancel();
                    return;
                }
                this.subscription = subscription;
            }
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(String line) {
            synchronized (OpenRouterStreamingLlmProvider.this) {
                if (current != this) {
                    return;
                }
                if (line.isEmpty()) {
                    dispatch();
                } else if (line.startsWith("data:")) {
                    String fragment = line.substring(5);
                    if (fragment.startsWith(" ")) {
                        fragment = fragment.substring(1);
                    }
                    if (data.length() + fragment.length() >= MAX_EVENT_LENGTH) {
                        finish(this, failure(Category.UNKNOWN, false, "Oversized SSE event."));
                        return;
                    }
                    if (data.length() > 0) {
                        data.append('\n');
                    }
                    data.append(fragment);
                }
            }
        }

        private void dispatch() {
            if (!data.isEmpty()) {
                String event = data.toString();
                data.setLength(0);
                handleEvent(this, event);
            }
        }

        @Override
        public void onError(Throwable failure) {
            finish(this, failure(Category.UNAVAILABLE, false, "SSE stream was interrupted."));
        }

        @Override
        public void onComplete() {
            synchronized (OpenRouterStreamingLlmProvider.this) {
                if (current == this) {
                    dispatch();
                    if (!"unknown".equals(finishReason)) {
                        finishStream(this);
                    } else {
                        finish(this, failure(Category.UNKNOWN, false, "SSE stream ended before completion."));
                    }
                }
            }
        }
    }
}
