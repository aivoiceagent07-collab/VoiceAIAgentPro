package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.annotation.Scope;

enum TtsState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    READY,
    STREAMING,
    FAILED,
    CLOSED
}


@Component
@Scope("prototype")
public class SarvamStreamingTtsProvider implements StreamingTtsProvider {

    private static final Logger log = LoggerFactory.getLogger(SarvamStreamingTtsProvider.class);
    private static final int CONNECT_TIMEOUT_SECONDS = 10;
    
    // Unique ID for tracking this provider instance in logs
    private final String providerId = java.util.UUID.randomUUID().toString().substring(0, 8);

    private TtsListener listener;
    private final String apiKey;
    private final ObjectMapper objectMapper;
    private WebSocket webSocket;
    private final AtomicReference<TtsState> state = new AtomicReference<>(TtsState.DISCONNECTED);
    private final Object bufferLock = new Object();
    private final StringBuilder pendingText = new StringBuilder();
    private final StringBuilder incomingTextBuffer = new StringBuilder();
    private final AtomicInteger sendSequence = new AtomicInteger(0);
    private final AtomicReference<java.util.concurrent.CompletableFuture<WebSocket>> lastSendFuture = new AtomicReference<>(null);

    private java.util.concurrent.CompletableFuture<WebSocket> enqueueSend(String payload) {
        java.util.concurrent.CompletableFuture<WebSocket> next = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<WebSocket> current = lastSendFuture.getAndSet(next);

        if (current == null) {
            webSocket.sendText(payload, true).whenComplete((ws, ex) -> {
                if (ex != null) next.completeExceptionally(ex);
                else next.complete(ws);
            });
        } else {
            current.whenComplete((ws, ex) -> {
                if (state.get() == TtsState.FAILED || state.get() == TtsState.CLOSED) {
                    next.completeExceptionally(new IllegalStateException("Socket closed or failed"));
                    return;
                }
                webSocket.sendText(payload, true).whenComplete((ws2, ex2) -> {
                    if (ex2 != null) next.completeExceptionally(ex2);
                    else next.complete(ws2);
                });
            });
        }
        return next;
    }

    public SarvamStreamingTtsProvider(
            @Value("${SARVAM_API_KEY:}") String apiKey,
            ObjectMapper objectMapper) {
        this.apiKey = apiKey;
        this.objectMapper = objectMapper;
    }

    private final java.util.concurrent.atomic.AtomicBoolean firstAudioLogged = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean completionSignalled = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile Double connectionLatencyMs;
    private long connectStartNanos = -1;

    @Override
    public Double getConnectionLatencyMs() {
        return connectionLatencyMs;
    }

    @Override
    public void setListener(TtsListener listener) {
        this.listener = listener;
    }

    private TtsConfig config;
    private boolean isFlushPending = false;

    @Override
    public void startStream(TtsConfig config) {
        if (apiKey == null || apiKey.isEmpty()) {
            if (listener != null) listener.onError(new IllegalStateException("Sarvam API key not configured"));
            return;
        }
        this.config = config;
    }

    private void doStartStream() {
        if (apiKey == null || apiKey.isEmpty()) {
            if (listener != null) listener.onError(new IllegalStateException("Sarvam API key not configured"));
            return;
        }
        
        if (!state.compareAndSet(TtsState.DISCONNECTED, TtsState.CONNECTING)) {
            return;
        }
        
        connectStartNanos = System.nanoTime();
        log.info("[TTS_TRACE] providerId={} EVENT=CONNECT_START state={} model={} ts={}", providerId, TtsState.CONNECTING, config.model(), System.currentTimeMillis());

        try {
            String ttsModel = config.model() != null ? config.model() : "bulbul:v3";
            log.info("[TTS_LIFECYCLE] TTS_CONNECT_START providerId={} uri=wss://api.sarvam.ai/text-to-speech/ws?model={}&send_completion_event=true", providerId, ttsModel);
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
                    .build();
            
            client.newWebSocketBuilder()
                    .header("Api-Subscription-Key", apiKey)
                    .buildAsync(URI.create("wss://api.sarvam.ai/text-to-speech/ws?model=" + ttsModel + "&send_completion_event=true"), new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket socket) {
                            if (connectStartNanos > 0) {
                                connectionLatencyMs = (System.nanoTime() - connectStartNanos) / 1_000_000.0;
                            }
                            synchronized (bufferLock) {
                                TtsState currentState = state.get();
                                log.info("[TTS_TRACE] providerId={} EVENT=OPEN stateBefore={} stateAfter={} connLatencyMs={} ts={}", providerId, currentState, (currentState == TtsState.CLOSED || currentState == TtsState.FAILED ? currentState : TtsState.CONNECTED), connectionLatencyMs, System.currentTimeMillis());
                                
                                if (currentState == TtsState.FAILED || currentState == TtsState.CLOSED) {
                                    socket.sendClose(WebSocket.NORMAL_CLOSURE, "Stale callback");
                                    return;
                                }
                                SarvamStreamingTtsProvider.this.webSocket = socket;
                                lastSendFuture.set(null);
                                state.compareAndSet(TtsState.CONNECTING, TtsState.CONNECTED);
                            }
                            
                            log.info("[TTS_LIFECYCLE] TTS_OPEN providerId={}", providerId);
                            
                            // VERIFIED: Initialization schema requires sending a "config" JSON object immediately.
                            try {
                                String configJson = buildConfigPayload(config);
                                log.info("[TTS_DIAGNOSTIC] Sending TTS config payload. Model={}, VoiceID={}, Payload={}", config.model(), config.voiceId(), configJson);
                                log.info("[TTS_TRACE] providerId={} EVENT=CONFIG_SEND_START ts={}", providerId, System.currentTimeMillis());
                                enqueueSend(configJson).thenAccept(v -> {
                                    log.info("[TTS_TRACE] providerId={} EVENT=CONFIG_SEND_COMPLETE ts={}", providerId, System.currentTimeMillis());
                                    if (state.get() == TtsState.CONNECTED) {
                                        state.compareAndSet(TtsState.CONNECTED, TtsState.READY);
                                        log.info("[TTS_TRACE] providerId={} EVENT=READY ts={}", providerId, System.currentTimeMillis());
                                        log.info("[TTS_LIFECYCLE] TTS_READY providerId={}", providerId);
                                        synchronized (bufferLock) {
                                            if (pendingText.length() > 0) {
                                                String text = pendingText.toString();
                                                pendingText.setLength(0);
                                                streamText(text);
                                            }
                                            if (isFlushPending) {
                                                flush();
                                            }
                                        }
                                    }
                                });
                                log.info("[TTS_LIFECYCLE] TTS_CONFIG_SENT providerId={} payload={}", providerId, configJson);
                            } catch (Exception e) {
                                state.set(TtsState.FAILED);
                                log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=config error={}", providerId, e.getMessage());
                                if (listener != null) listener.onError(e);
                            }
                            
                            WebSocket.Listener.super.onOpen(webSocket);
                        }

                        @Override
                        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                            if (state.get() == TtsState.FAILED || state.get() == TtsState.CLOSED) {
                                return WebSocket.Listener.super.onBinary(webSocket, data, last);
                            }
                            byte[] chunk = new byte[data.remaining()];
                            data.get(chunk);
                            if (listener != null) listener.onAudioChunk(chunk);
                            
                            return WebSocket.Listener.super.onBinary(webSocket, data, last);
                        }
                        
                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            incomingTextBuffer.append(data);
                            if (last) {
                                String jsonStr = incomingTextBuffer.toString();
                                incomingTextBuffer.setLength(0); // clear for next message
                                
                                try {
                                    ObjectNode msg = (ObjectNode) objectMapper.readTree(jsonStr);
                                    String type = msg.has("type") ? msg.get("type").asText() : "unknown";
                                    log.info("[TTS_INBOUND] type={} length={} ts={}", type, jsonStr.length(), System.currentTimeMillis());

                                    if ("audio".equals(type)) {
                                        if (msg.has("data") && msg.get("data").has("audio")) {
                                            String base64Audio = msg.get("data").get("audio").asText();
                                            byte[] audioBytes = Base64.getDecoder().decode(base64Audio);
                                            if (firstAudioLogged.compareAndSet(false, true)) {
                                                log.info("[TTS_TRACE] providerId={} EVENT=FIRST_AUDIO bytes={} ts={}", providerId, audioBytes.length, System.currentTimeMillis());
                                            }
                                            log.info("[TTS_AUDIO_RECEIVED] bytes={} ts={}", audioBytes.length, System.currentTimeMillis());
                                            if (listener != null) listener.onAudioChunk(audioBytes);
                                        }
                                    } else if ("error".equals(type)) {
                                        String m = "", c = "", req = "";
                                        if (msg.has("data")) {
                                            com.fasterxml.jackson.databind.JsonNode dataNode = msg.get("data");
                                            m = dataNode.has("message") ? dataNode.get("message").asText() : "";
                                            c = dataNode.has("code") ? dataNode.get("code").asText() : "";
                                            req = dataNode.has("request_id") ? dataNode.get("request_id").asText() : "";
                                        }
                                        log.info("[TTS_TRACE] providerId={} EVENT=SARVAM_ERROR state={} code={} requestId={} message=\"{}\" ts={}", providerId, state.get(), c, req, m, System.currentTimeMillis());
                                        log.error("[TTS_ERROR] type=error message={} ts={}", jsonStr, System.currentTimeMillis());
                                        if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                                            String errMsg = String.format("%s (code: %s, request_id: %s)", m, c, req);
                                            if (listener != null) listener.onError(new RuntimeException("Provider Error: " + errMsg));
                                            webSocket.sendClose(1011, "Provider Error");
                                        }
                                    } else if ("event".equals(type)) {
                                        if (msg.has("data") && msg.hasNonNull("data") && msg.get("data").has("event_type") && "final".equals(msg.get("data").get("event_type").asText())) {
                                            if (state.get() != TtsState.FAILED && state.get() != TtsState.CLOSED && completionSignalled.compareAndSet(false, true)) {
                                                log.info("[TTS_TRACE] providerId={} EVENT=TTS_FINAL ts={}", providerId, System.currentTimeMillis());
                                                log.info("[TTS_TRACE] providerId={} EVENT=TTS_COMPLETE ts={}", providerId, System.currentTimeMillis());
                                                // Change state to STREAMING/CLOSED logic: we will let onClose handle the listener.onComplete or we can do it here.
                                                // "determine whether logical TTS provider should: A. send normal close immediately after FINAL... Choose based on the existing AgentRuntime contract."
                                                // If we call webSocket.sendClose(1000, "Completed"), onClose will be invoked. 
                                                // Let's close the socket.
                                                log.info("[TTS_TRACE] providerId={} EVENT=TTS_CLOSE_AFTER_FINAL ts={}", providerId, System.currentTimeMillis());
                                                webSocket.sendClose(1000, "Completed");
                                            }
                                        }
                                    }
                                } catch (Exception e) {
                                    log.error("[TTS_ERROR] type={} message={} ts={}", e.getClass().getSimpleName(), e.getMessage(), System.currentTimeMillis());
                                }
                            }
                            return WebSocket.Listener.super.onText(webSocket, data, last);
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            TtsState prevState = state.getAndSet(TtsState.CLOSED);
                            log.info("[TTS_TRACE] providerId={} EVENT=CLOSE status={} reason=\"{}\" prevState={} ts={}", providerId, statusCode, reason, prevState, System.currentTimeMillis());
                            log.info("[TTS_CLOSE] code={} reason=\"{}\" ts={}", statusCode, reason, System.currentTimeMillis());
                            if (prevState != TtsState.FAILED && prevState != TtsState.CLOSED && listener != null) {
                                listener.onComplete();
                            }
                            return null;
                        }

                        @Override
                        public void onError(WebSocket webSocket, Throwable error) {
                            log.error("[TTS_ERROR] type={} message=\"{}\" ts={}", error.getClass().getSimpleName(), error.getMessage(), System.currentTimeMillis());
                            if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                                log.error("[TTS_LIFECYCLE] TTS_ERROR providerId={} error={}", providerId, error.getMessage(), error);
                                if (listener != null) listener.onError(error);
                            }
                        }
                    })
                    .orTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .exceptionally(ex -> {
                        if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                            log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=connect timeout/error={}", providerId, ex.getMessage());
                            if (listener != null) listener.onError(ex);
                        }
                        return null;
                    });
        } catch (Exception e) {
            if (listener != null) listener.onError(e);
        }
    }

    private boolean containsSpeakableCharacter(String text) {
        int len = text.length();
        for (int i = 0; i < len; ) {
            int codePoint = text.codePointAt(i);
            if (Character.isLetterOrDigit(codePoint)) {
                return true;
            }
            i += Character.charCount(codePoint);
        }
        return false;
    }

    private void sendToSarvam(String text) {
        text = text.replaceAll("[*#_]", ""); // Strip markdown
        if (text.isEmpty()) {
            return;
        }
        try {
            int seq = sendSequence.incrementAndGet();
            log.info("[TTS_TRACE] providerId={} EVENT=TEXT_SEND sequence={} length={} state={} ts={}", providerId, seq, text.length(), state.get(), System.currentTimeMillis());
            
            String escaped = text.replace("\n", "<NEWLINE>").replace("\r", "<CR>").replace("\t", "<TAB>");
            String preview = escaped.length() > 20 ? escaped.substring(0, 20) + "..." : escaped;
            log.info("[TTS_TEXT_SEND] seq={} length={} preview=\"{}\" ts={}", seq, text.length(), preview, System.currentTimeMillis());

            ObjectNode textData = objectMapper.createObjectNode();
            textData.put("text", text);
            
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "text");
            msg.set("data", textData);
            
            String payload = msg.toString();
            enqueueSend(payload)
                .thenAccept(v -> {
                    log.info("[TTS_TRACE] providerId={} EVENT=TEXT_SEND_COMPLETE sequence={} ts={}", providerId, seq, System.currentTimeMillis());
                    log.info("[TTS_TEXT_SEND_RESULT] seq={} result=SUCCESS ts={}", seq, System.currentTimeMillis());
                })
                .exceptionally(ex -> {
                    log.error("[TTS_TEXT_SEND_RESULT] seq={} result=FAILURE error={} ts={}", seq, ex.getMessage(), System.currentTimeMillis());
                    if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                        log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=send_text error={}", providerId, ex.getMessage());
                        if (listener != null) listener.onError(ex);
                    }
                    return null;
                });
        } catch (Exception e) {
            log.error("[TTS_ERROR] type={} message={} ts={}", e.getClass().getSimpleName(), e.getMessage(), System.currentTimeMillis());
            if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=send_text_exception error={}", providerId, e.getMessage(), e);
                if (listener != null) listener.onError(e);
            }
        }
    }

    @Override
    public void streamText(String textChunk) {
        if (textChunk == null || textChunk.isEmpty()) {
            return;
        }
        TtsState currentState = state.get();
        if (currentState == TtsState.FAILED || currentState == TtsState.CLOSED) {
            return;
        }
        
        synchronized (bufferLock) {
            if (state.get() == TtsState.FAILED || state.get() == TtsState.CLOSED) {
                return;
            }
            pendingText.append(textChunk);
            
            currentState = state.get();
            boolean isDisconnected = (currentState == TtsState.DISCONNECTED);
            boolean isReady = (currentState == TtsState.READY || currentState == TtsState.STREAMING);

            if (isDisconnected || isReady) {
                int boundaryIdx = -1;
                for (int i = pendingText.length() - 1; i >= 0; i--) {
                    char c = pendingText.charAt(i);
                    if (c == '.' || c == '?' || c == '!' || c == '\n' || c == '।' || c == '॥') {
                        int endIdx = i;
                        while (endIdx + 1 < pendingText.length() && Character.isWhitespace(pendingText.charAt(endIdx + 1))) {
                            endIdx++;
                        }
                        boundaryIdx = endIdx;
                        break;
                    }
                }

                if (boundaryIdx == -1 && pendingText.length() > 60) {
                    for (int i = pendingText.length() - 1; i >= 0; i--) {
                        char c = pendingText.charAt(i);
                        if (c == ',' || c == ';' || c == ':') {
                            int endIdx = i;
                            while (endIdx + 1 < pendingText.length() && Character.isWhitespace(pendingText.charAt(endIdx + 1))) {
                                endIdx++;
                            }
                            boundaryIdx = endIdx;
                            break;
                        }
                    }
                }

                if (boundaryIdx == -1 && pendingText.length() > 100) {
                    for (int i = pendingText.length() - 1; i >= 0; i--) {
                        if (Character.isWhitespace(pendingText.charAt(i))) {
                            boundaryIdx = i;
                            break;
                        }
                    }
                }
                
                if (boundaryIdx != -1) {
                    if (isDisconnected) {
                        doStartStream();
                    } else {
                        String toSend = pendingText.substring(0, boundaryIdx + 1);
                        if (containsSpeakableCharacter(toSend)) {
                            sendToSarvam(toSend);
                            pendingText.delete(0, boundaryIdx + 1);
                            if (state.get() == TtsState.READY) {
                                state.compareAndSet(TtsState.READY, TtsState.STREAMING);
                            }
                        } else {
                            pendingText.delete(0, boundaryIdx + 1);
                        }
                    }
                }
            }
        }
    }

    @Override
    public void flush() {
        synchronized (bufferLock) {
            TtsState currentState = state.get();
            if (currentState == TtsState.FAILED || currentState == TtsState.CLOSED) {
                return;
            }
            if (currentState == TtsState.DISCONNECTED) {
                if (pendingText.length() > 0 && containsSpeakableCharacter(pendingText.toString())) {
                    isFlushPending = true;
                    doStartStream();
                    return;
                } else {
                    return; // nothing to send
                }
            }
            if (currentState == TtsState.CONNECTING) {
                isFlushPending = true;
                return;
            }

            if (pendingText.length() > 0) {
                String toSend = pendingText.toString();
                if (!containsSpeakableCharacter(toSend)) {
                    log.info("[TTS_LIFECYCLE] Dropping terminal punctuation/whitespace-only fragment: \"{}\"", toSend);
                } else {
                    if (!toSend.endsWith(" ")) {
                        toSend = toSend + " ";
                    }
                    if (containsSpeakableCharacter(toSend)) {
                        sendToSarvam(toSend);
                        if (state.get() == TtsState.READY) {
                            state.compareAndSet(TtsState.READY, TtsState.STREAMING);
                        }
                    }
                }
                pendingText.setLength(0);
            }
            
            try {
                int seq = sendSequence.incrementAndGet();
                log.info("[TTS_TRACE] providerId={} EVENT=FLUSH_SEND sequence={} state={} ts={}", providerId, seq, state.get(), System.currentTimeMillis());
                ObjectNode msg = objectMapper.createObjectNode();
                msg.put("type", "flush");
                String payload = msg.toString();
                
                enqueueSend(payload)
                    .thenAccept(v -> {
                        log.info("[TTS_TRACE] providerId={} EVENT=FLUSH_SEND_COMPLETE sequence={} ts={}", providerId, seq, System.currentTimeMillis());
                        log.info("[TTS_TEXT_SEND_RESULT] seq={} result=SUCCESS (flush) ts={}", seq, System.currentTimeMillis());
                        log.info("[TTS_LIFECYCLE] TTS_FLUSH providerId={}", providerId);
                    })
                    .exceptionally(ex -> {
                        log.error("[TTS_TEXT_SEND_RESULT] seq={} result=FAILURE (flush) error={} ts={}", seq, ex.getMessage(), System.currentTimeMillis());
                        if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                            log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=send_flush error={}", providerId, ex.getMessage());
                            if (listener != null) listener.onError(ex);
                        }
                        return null;
                    });
            } catch (Exception e) {
                log.error("[TTS_ERROR] type={} message={} ts={}", e.getClass().getSimpleName(), e.getMessage(), System.currentTimeMillis());
                if (state.getAndSet(TtsState.FAILED) != TtsState.FAILED) {
                    log.error("[TTS_LIFECYCLE] TTS_FAILED providerId={} phase=send_flush_exception error={}", providerId, e.getMessage(), e);
                    if (listener != null) listener.onError(e);
                }
            }
        }
    }

    @Override
    public void cancel() {
        TtsState oldState = state.getAndSet(TtsState.CLOSED);
        log.info("[TTS_TRACE] providerId={} EVENT=CANCEL stateBefore={} hasSocket={} ts={}", providerId, oldState, (webSocket != null), System.currentTimeMillis());
        if (oldState == TtsState.CLOSED || oldState == TtsState.FAILED) {
            return;
        }

        log.info("[TTS_LIFECYCLE] TTS_CLOSE_INITIATED providerId={}", providerId);
        synchronized (bufferLock) {
            pendingText.setLength(0);
            if (webSocket != null) {
                log.info("[TTS_TRACE] providerId={} EVENT=CLOSE status=1000 reason=\"Cancelled\" prevState={} ts={}", providerId, oldState, System.currentTimeMillis());
                log.info("[TTS_CLOSE] application-initiated close sent ts={}", System.currentTimeMillis());
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Cancelled");
            }
        }
    }

    String buildConfigPayload(TtsConfig config) {
        String langCode = config.language();
        // bulbul:v4-flash does not support 'enhi' language_code natively, it throws an invalid dictionary error.
        // It requires mapping the language_code to 'hi-IN' while keeping the _enhi_ speaker.
        if ("enhi".equals(langCode) && config.model() != null && config.model().contains("v4-flash")) {
            langCode = "hi-IN";
        }

        ObjectNode dataNode = objectMapper.createObjectNode();
        dataNode.put("language_code", langCode);
        dataNode.put("speaker", config.voiceId());
        dataNode.put("output_audio_codec", "linear16");
        dataNode.put("speech_sample_rate", 16000);

        ObjectNode configMsg = objectMapper.createObjectNode();
        configMsg.put("type", "config");
        configMsg.set("data", dataNode);

        return configMsg.toString();
    }
}
