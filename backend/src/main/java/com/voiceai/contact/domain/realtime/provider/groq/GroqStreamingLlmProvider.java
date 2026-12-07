package com.voiceai.contact.domain.realtime.provider.groq;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

@Component
@Scope("prototype")
@ConditionalOnProperty(name = "llm.provider", havingValue = "groq")
public class GroqStreamingLlmProvider implements StreamingLlmProvider {

    private static final String GROQ_PROD_BASE_URL = "https://api.groq.com";

    private static final Logger log = LoggerFactory.getLogger(GroqStreamingLlmProvider.class);
    
    private LlmListener listener;
    private final String apiKey;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private AtomicBoolean currentCancelled = new AtomicBoolean(false);
    private CompletableFuture<Void> currentRequest;

    public GroqStreamingLlmProvider(
            @Value("${GROQ_API_KEY:}") String apiKey,
            ObjectMapper objectMapper) {
        this.apiKey = apiKey;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newHttpClient();
    }

    @Override
    public void setListener(LlmListener listener) {
        this.listener = listener;
    }

    @Override
    public void streamChat(List<ChatMessage> messages, LlmConfig config) {
        AtomicBoolean streamCancelled = new AtomicBoolean(false);
        this.currentCancelled = streamCancelled;
        final LlmListener streamListener = this.listener;
        
        if (apiKey == null || apiKey.isEmpty()) {
            if (streamListener != null) streamListener.onError(new IllegalStateException("Groq API key not configured"));
            return;
        }

        try {
            ObjectNode payloadNode = objectMapper.createObjectNode();
            payloadNode.put("model", config.model());
            payloadNode.put("temperature", config.temperature());
            payloadNode.put("stream", true);

            ArrayNode messagesArray = payloadNode.putArray("messages");
            
            // Add system prompt first
            ObjectNode systemNode = objectMapper.createObjectNode();
            systemNode.put("role", "system");
            systemNode.put("content", config.systemPrompt());
            messagesArray.add(systemNode);

            // Add conversation history
            for (ChatMessage msg : messages) {
                ObjectNode msgNode = objectMapper.createObjectNode();
                msgNode.put("role", msg.getRole());
                msgNode.put("content", msg.getContent());
                messagesArray.add(msgNode);
            }

            String payload = objectMapper.writeValueAsString(payloadNode);

            log.info("[Groq] Sending request: model={} contextTurns={}", config.model(), messages.size());

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(getBaseUrl() + "/openai/v1/chat/completions"))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            CompletableFuture<Void> future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                    .thenAccept(response -> {
                        if (response.statusCode() != 200) {
                            StringBuilder errorBody = new StringBuilder();
                            response.body().forEach(line -> errorBody.append(line).append("\n"));
                            log.error("[Groq] API error: status={} model={} body={}", response.statusCode(), config.model(), errorBody.toString().trim());
                            if (streamListener != null) streamListener.onError(new RuntimeException(
                                "Groq API error: " + response.statusCode() + " | model=" + config.model() + " | body=" + errorBody.toString().trim()));
                            return;
                        }
                        
                        Stream<String> lines = response.body();
                        lines.takeWhile(line -> !streamCancelled.get()).forEach(line -> {
                            if (line.isBlank()) return;
                            if (line.startsWith("data: [DONE]")) {
                                if (streamListener != null) streamListener.onComplete();
                                return;
                            }
                            if (line.startsWith("data: ")) {
                                String jsonStr = line.substring(6);
                                try {
                                    JsonNode root = objectMapper.readTree(jsonStr);
                                    JsonNode choices = root.path("choices");
                                    if (choices.isArray() && choices.size() > 0) {
                                        JsonNode delta = choices.get(0).path("delta");
                                        if (delta.has("content")) {
                                            String content = delta.get("content").asText();
                                            if (streamListener != null) streamListener.onToken(content);
                                        }
                                    }
                                } catch (Exception e) {
                                    log.error("Failed to parse SSE line", e);
                                }
                            }
                        });
                    })
                    .exceptionally(t -> {
                        if (!streamCancelled.get() && streamListener != null) {
                            streamListener.onError(t);
                        }
                        return null;
                    });
            
            this.currentRequest = future;

        } catch (Exception e) {
            if (streamListener != null) streamListener.onError(e);
        }
    }

    @Override
    public void cancel() {
        if (this.currentCancelled != null) {
            this.currentCancelled.set(true);
        }
        if (currentRequest != null && !currentRequest.isDone()) {
            currentRequest.cancel(true);
        }
    }
    
    /**
     * Returns the Groq API base URL. Overridable in tests to point to a local mock server.
     */
    protected String getBaseUrl() {
        return GROQ_PROD_BASE_URL;
    }
}
