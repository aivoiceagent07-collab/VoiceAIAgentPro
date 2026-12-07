package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.config.SttConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.Base64;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@Scope("prototype")
public class SarvamStreamingSttProvider implements StreamingSttProvider {

    private static final Logger log = LoggerFactory.getLogger(SarvamStreamingSttProvider.class);

    private SttListener listener;
    private final String apiKey;
    private final ObjectMapper objectMapper;
    private WebSocket webSocket;
    private volatile Double connectionLatencyMs;
    private final AtomicInteger inFlightSends = new AtomicInteger(0);
    private static final int MAX_IN_FLIGHT_SENDS = 50;
    private final java.util.concurrent.atomic.AtomicLong inFlightBytes = new java.util.concurrent.atomic.AtomicLong(0);
    private static final long MAX_IN_FLIGHT_BYTES = 512000;

    public SarvamStreamingSttProvider(
            @Value("${SARVAM_API_KEY:}") String apiKey,
            ObjectMapper objectMapper) {
        this.apiKey = apiKey;
        this.objectMapper = objectMapper;
    }

    @Override
    public Double getConnectionLatencyMs() {
        return connectionLatencyMs;
    }

    @Override
    public void setListener(SttListener listener) {
        this.listener = listener;
    }

    @Override
    public void startStream(SttConfig config) {
        if (apiKey == null || apiKey.isEmpty()) {
            if (listener != null) listener.onError(new IllegalStateException("Sarvam API key not configured"));
            return;
        }

        try {
            final long connectStartNanos = System.nanoTime();
            HttpClient client = HttpClient.newHttpClient();
            
            String sttLanguageCode = config.language();
            String extraParams = "";
            String sttModel = config.model() != null ? config.model() : "saaras:v3-realtime";

            if ("enhi".equals(sttLanguageCode) || "auto".equals(sttLanguageCode)) {
                sttLanguageCode = "auto";
                extraParams = "&mode=codemix";
            } else if (!"hi-IN".equals(sttLanguageCode) && !"en-IN".equals(sttLanguageCode) && !"ta-IN".equals(sttLanguageCode) && !"bn-IN".equals(sttLanguageCode)) {
                if (listener != null) listener.onError(new IllegalArgumentException("Unsupported STT language code: " + sttLanguageCode));
                return;
            }

            String queryParams = String.format("language_code=%s&model=%s&stream_type=fast&endpointing=vad&encoding=linear16&sample_rate=16000%s",
                    sttLanguageCode, sttModel, extraParams);
            
            String url = "wss://api.sarvam.ai/speech-to-text-realtime/ws?" + queryParams;

            client.newWebSocketBuilder()
                    .header("Api-Subscription-Key", apiKey)
                    .buildAsync(URI.create(url), new WebSocket.Listener() {
                        @Override
                        public void onOpen(WebSocket webSocket) {
                            connectionLatencyMs = (System.nanoTime() - connectStartNanos) / 1_000_000.0;
                            SarvamStreamingSttProvider.this.webSocket = webSocket;
                            log.info("[Provider-{}] Sarvam STT WebSocket Connected in {} ms to URL: {}", SarvamStreamingSttProvider.this.hashCode(), connectionLatencyMs, url);
                            webSocket.request(1);
                        }

                        @Override
                        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                            String rawMessage = data.toString();
                            log.info("[Provider-{}] Received raw text message: {}", SarvamStreamingSttProvider.this.hashCode(), rawMessage);
                            
                            try {
                                JsonNode root = objectMapper.readTree(rawMessage);
                                log.info("[Provider-{}] JSON parsing succeeded", SarvamStreamingSttProvider.this.hashCode());
                                
                                if (root.has("event")) {
                                    String eventType = root.get("event").asText();
                                    log.info("[Provider-{}] Extracted event type: {}", SarvamStreamingSttProvider.this.hashCode(), eventType);
                                    
                                    try {
                                        switch (eventType) {
                                            case "transcript.partial":
                                                if (listener != null && root.has("text")) {
                                                    String utteranceId = root.has("utterance_id") ? root.get("utterance_id").asText() : "";
                                                    Double confidence = root.has("confidence") ? root.get("confidence").asDouble() : null;
                                                    log.info("[Provider-{}] Routing to onPartialTranscript", SarvamStreamingSttProvider.this.hashCode());
                                                    listener.onPartialTranscript(new com.voiceai.contact.domain.realtime.provider.SttEvent(utteranceId, root.get("text").asText(), eventType, confidence));
                                                }
                                                break;
                                            case "transcript.final":
                                                if (listener != null && root.has("text")) {
                                                    String utteranceId = root.has("utterance_id") ? root.get("utterance_id").asText() : "";
                                                    Double confidence = root.has("confidence") ? root.get("confidence").asDouble() : null;
                                                    log.info("[Provider-{}] Routing to onFinalTranscript", SarvamStreamingSttProvider.this.hashCode());
                                                    listener.onFinalTranscript(new com.voiceai.contact.domain.realtime.provider.SttEvent(utteranceId, root.get("text").asText(), eventType, confidence));
                                                }
                                                break;
                                            case "vad.speech_start":
                                                if (listener != null) {
                                                    String utteranceId = root.has("utterance_id") ? root.get("utterance_id").asText() : "";
                                                    listener.onSpeechStart(new com.voiceai.contact.domain.realtime.provider.SttEvent(utteranceId, "", eventType, null));
                                                }
                                                break;
                                            case "vad.speech_end":
                                                if (listener != null) {
                                                    String utteranceId = root.has("utterance_id") ? root.get("utterance_id").asText() : "";
                                                    listener.onSpeechEnd(new com.voiceai.contact.domain.realtime.provider.SttEvent(utteranceId, "", eventType, null));
                                                }
                                                break;
                                            case "error":
                                                if (listener != null) {
                                                    String code = root.has("code") ? root.get("code").asText() : "";
                                                    if ("inactivity_timeout".equals(code) || (root.has("status_code") && root.get("status_code").asInt() == 408)) {
                                                        log.info("[Provider-{}] STT Inactivity Timeout. Triggering controlled shutdown.", SarvamStreamingSttProvider.this.hashCode());
                                                        listener.onTimeout();
                                                    } else if (root.has("is_fatal") && root.get("is_fatal").asBoolean()) {
                                                        log.error("[Provider-{}] Fatal STT Error: {}", SarvamStreamingSttProvider.this.hashCode(), root.has("message") ? root.get("message").asText() : "Unknown");
                                                        listener.onError(new IllegalStateException("Fatal STT Error: " + (root.has("message") ? root.get("message").asText() : "Unknown")));
                                                    } else if (root.has("message")) {
                                                        listener.onError(new RuntimeException("Sarvam Error: " + root.get("message").asText()));
                                                    }
                                                }
                                                break;
                                            case "session.begin":
                                            case "session.end":
                                                log.info("[Provider-{}] Received session event: {}", SarvamStreamingSttProvider.this.hashCode(), eventType);
                                                break;
                                            default:
                                                log.warn("[Provider-{}] Unrecognized event type: {}", SarvamStreamingSttProvider.this.hashCode(), eventType);
                                        }
                                    } catch (Throwable callbackEx) {
                                        log.error("[Provider-{}] Exception in listener callback", SarvamStreamingSttProvider.this.hashCode(), callbackEx);
                                    }
                                } else {
                                    log.warn("[Provider-{}] JSON message did not contain 'event' field", SarvamStreamingSttProvider.this.hashCode());
                                }
                            } catch (Throwable e) {
                                log.error("[Provider-{}] Exception processing text message", SarvamStreamingSttProvider.this.hashCode(), e);
                                try {
                                    if (listener != null) listener.onError(e);
                                } catch (Throwable innerE) {
                                    log.error("Exception inside onError", innerE);
                                }
                            }
                            webSocket.request(1);
                            return null;
                        }

                        @Override
                        public CompletionStage<?> onBinary(WebSocket webSocket, java.nio.ByteBuffer data, boolean last) {
                            log.warn("[Provider-{}] Received unexpected raw binary message of length: {}", SarvamStreamingSttProvider.this.hashCode(), data.remaining());
                            webSocket.request(1);
                            return null;
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                            log.info("[Provider-{}] Sarvam STT WebSocket Closed: status={} reason={}", SarvamStreamingSttProvider.this.hashCode(), statusCode, reason);
                            return null;
                        }

                        @Override
                        public void onError(WebSocket webSocket, Throwable error) {
                            log.error("[Provider-{}] Sarvam STT WebSocket Error callback triggered", SarvamStreamingSttProvider.this.hashCode(), error);
                            if (listener != null) listener.onError(error);
                        }
                    })
                    .exceptionally(ex -> {
                        log.error("[Provider-{}] Failed to connect to Sarvam STT URL: {}", SarvamStreamingSttProvider.this.hashCode(), url, ex);
                        if (listener != null) listener.onError(ex);
                        return null;
                    });
        } catch (Exception e) {
            log.error("[Provider-{}] Exception in startStream", this.hashCode(), e);
            if (listener != null) listener.onError(e);
        }
    }

    @Override
    public void stopStream() {
        if (webSocket != null) {
            try {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Stopping");
            } catch (Exception ignore) {}
            webSocket = null;
        }
    }

    @Override
    public void onAudioFrame(byte[] pcmData) {
        if (webSocket == null) {
            return;
        }

        String payloadString;
        int payloadBytes;
        try {
            String base64Audio = Base64.getEncoder().encodeToString(pcmData);
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("event", "audio_input");
            payload.put("audio", base64Audio);
            payloadString = payload.toString();
            payloadBytes = payloadString.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        } catch (Exception e) {
            if (listener != null) listener.onError(e);
            return;
        }
        boolean reserved = false;
        Exception rejectionException = null;
        
        synchronized (this) {
            if (inFlightSends.get() >= MAX_IN_FLIGHT_SENDS) {
                rejectionException = new IllegalStateException("STT WebSocket send backpressure limit exceeded: " + MAX_IN_FLIGHT_SENDS + " sends");
            } else if (inFlightBytes.get() + payloadBytes > MAX_IN_FLIGHT_BYTES) {
                rejectionException = new IllegalStateException("STT WebSocket send byte backpressure limit exceeded: " + MAX_IN_FLIGHT_BYTES + " bytes");
            } else {
                inFlightSends.incrementAndGet();
                inFlightBytes.addAndGet(payloadBytes);
                reserved = true;
            }
        }
        
        if (!reserved) {
            log.warn("[Provider-{}] {}", this.hashCode(), rejectionException.getMessage());
            if (listener != null) listener.onError(rejectionException);
            return;
        }
        
        try {
            webSocket.sendText(payloadString, true)
                .whenComplete((ws, ex) -> {
                    inFlightSends.decrementAndGet();
                    inFlightBytes.addAndGet(-payloadBytes);
                    if (ex != null) {
                        log.error("[Provider-{}] Async send failed: {}", this.hashCode(), ex.getMessage());
                        // Do NOT call listener.onError(ex) here, as it triggers duplicate error handling
                        // and can mask fatal JSON errors. The WebSocket listener's onError/onClose will handle transport errors.
                    }
                });
        } catch (Exception e) {
            inFlightSends.decrementAndGet();
            inFlightBytes.addAndGet(-payloadBytes);
            log.error("[Provider-{}] Sync send failed: {}", this.hashCode(), e.getMessage());
        }
    }
}
