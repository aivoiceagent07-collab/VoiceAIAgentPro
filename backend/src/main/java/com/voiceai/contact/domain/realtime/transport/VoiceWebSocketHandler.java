package com.voiceai.contact.domain.realtime.transport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.agent.service.AgentMapperService;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntime;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeFactory;
import com.voiceai.contact.domain.realtime.runtime.VoiceLimits;
import com.voiceai.contact.hosting.PrivateAccessSession;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;

@Component
public class VoiceWebSocketHandler extends AbstractWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(VoiceWebSocketHandler.class);
    private static final String ACCESS_CLOSE_LISTENER = "voice.accessCloseListener";
    private static final int MAX_BINARY_PAYLOAD_SIZE = 32000; // 32KB max for a single audio frame

    private final AgentMapperService agentMapperService;
    private final RealtimeSessionRegistry sessionRegistry;
    private final ObjectMapper objectMapper;
    private final AgentRuntimeFactory agentRuntimeFactory;
    private final ProviderCapabilityService providerCapabilityService;

    private final VoiceLimits limits;
    private final java.util.concurrent.ScheduledThreadPoolExecutor deadlines =
            (java.util.concurrent.ScheduledThreadPoolExecutor) Executors.newScheduledThreadPool(2, task -> {
                Thread thread = new Thread(task, "voice-session-deadline");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<String, ScheduledFuture<?>> openSockets = new HashMap<>();

    public VoiceWebSocketHandler(AgentMapperService agentMapperService, RealtimeSessionRegistry sessionRegistry, ObjectMapper objectMapper, AgentRuntimeFactory agentRuntimeFactory, ProviderCapabilityService providerCapabilityService) {
        this(agentMapperService, sessionRegistry, objectMapper, agentRuntimeFactory, providerCapabilityService, VoiceLimits.defaults());
    }

    @Autowired
    public VoiceWebSocketHandler(AgentMapperService agentMapperService, RealtimeSessionRegistry sessionRegistry,
                                 ObjectMapper objectMapper, AgentRuntimeFactory agentRuntimeFactory,
                                 ProviderCapabilityService providerCapabilityService, VoiceLimits limits) {
        this.limits = limits;
        deadlines.setRemoveOnCancelPolicy(true);
        this.agentMapperService = agentMapperService;
        this.sessionRegistry = sessionRegistry;
        this.objectMapper = objectMapper;
        this.agentRuntimeFactory = agentRuntimeFactory;
        this.providerCapabilityService = providerCapabilityService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        synchronized (session) {
            boolean admitted = false;
            synchronized (openSockets) {
                if (openSockets.size() < limits.concurrentSessions() * 2 + 2) {
                    openSockets.put(session.getId(), deadlines.schedule(() -> {
                        synchronized (session) {
                            if (sessionRegistry.get(session.getId()).isEmpty()) {
                                closeTransport(session);
                            }
                        }
                    }, limits.socketStartSeconds(), TimeUnit.SECONDS));
                    admitted = true;
                }
            }
            if (!admitted || !watchAccess(session)) closeTransport(session);
        }
    }

    private boolean watchAccess(WebSocketSession session) {
        var access = session.getAttributes().get(PrivateAccessSession.ATTRIBUTE);
        if (!(access instanceof PrivateAccessSession privateSession)) return true;

        Runnable close = () -> {
            synchronized (session) {
                var running = sessionRegistry.get(session.getId());
                if (running.isPresent()) running.get().closeSession();
                else closeTransport(session);
            }
        };
        session.getAttributes().put(ACCESS_CLOSE_LISTENER, close);
        return privateSession.onRevoke(close);
    }

    private boolean accessIsActive(WebSocketSession session) {
        return !(session.getAttributes().get(PrivateAccessSession.ATTRIBUTE) instanceof PrivateAccessSession access)
                || access.isActive();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (!accessIsActive(session)) return;
        try {
            JsonNode root = objectMapper.readTree(message.getPayload());
            if (!root.has("event")) {
                sendError(session, "invalid_json", "Missing 'event' field");
                return;
            }

            String eventType = root.get("event").asText();
            if ("session.start".equals(eventType)) {
                synchronized (session) {
                    if (session.isOpen() && accessIsActive(session)) handleSessionStart(session, root);
                }
            } else if ("closing_playback_complete".equals(eventType)) {
                sessionRegistry.get(session.getId()).ifPresent(rs -> {
                    if (rs.getAgentRuntime() != null) {
                        rs.getAgentRuntime().acknowledgeClosingPlayback();
                    }
                });
            } else if ("playback_started".equals(eventType)) {
                int generation = root.has("generation") ? root.get("generation").asInt() : 0;
                sessionRegistry.get(session.getId()).ifPresent(rs -> {
                    if (rs.getAgentRuntime() != null) {
                        rs.getAgentRuntime().onBrowserPlaybackStarted(generation);
                    }
                });
            } else if ("playback_completed".equals(eventType)) {
                int generation = root.has("generation") ? root.get("generation").asInt() : 0;
                sessionRegistry.get(session.getId()).ifPresent(rs -> {
                    if (rs.getAgentRuntime() != null) {
                        rs.getAgentRuntime().onBrowserPlaybackCompleted(generation);
                    }
                });
            } else {
                sendError(session, "unsupported_event", "Unsupported event type");
            }
        } catch (Exception e) {
            log.warn("Invalid voice message type={}", e.getClass().getSimpleName());
            sendError(session, "malformed_json", "Malformed JSON");
        }
    }

    private void handleSessionStart(WebSocketSession session, JsonNode root) throws IOException {
        if (sessionRegistry.get(session.getId()).isPresent()) {
            sendError(session, "duplicate_start", "Session already started");
            return;
        }

        if (!root.has("agentId")) {
            sendError(session, "missing_agent_id", "Missing agentId");
            return;
        }

        String agentIdStr = root.get("agentId").asText();
        AgentRuntimeConfig config;
        try {
            java.util.UUID agentId = java.util.UUID.fromString(agentIdStr);
            config = agentMapperService.getRuntimeConfig(agentId);
        } catch (InvalidProviderCapabilityException e) {
            sendError(session, "llm_model_unavailable", e.getMessage());
            return;
        } catch (IllegalArgumentException e) {
            sendError(session, "invalid_agent", "Agent not found or invalid");
            return;
        }

        if (config.llmModel() != null && !providerCapabilityService.isValidLlmModel(config.llmModel())) {
            log.warn("Saved voice model is outside the configured capability list");
        }
        RealtimeSessionRegistry.Admission admission = sessionRegistry.reserve(session.getId(), limits.concurrentSessions());
        if (admission != RealtimeSessionRegistry.Admission.ACCEPTED) {
            boolean full = admission == RealtimeSessionRegistry.Admission.FULL;
            sendError(session, full ? "session_busy" : "duplicate_start",
                    full ? "Voice sessions are busy. Try again shortly." : "Session already started");
            return;
        }

        long expiresAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(limits.sessionSeconds());
        RealtimeSession realtimeSession = null;
        try {
            realtimeSession = new RealtimeSession(session, agentIdStr, config);
            realtimeSession.onRelease(() -> releaseSocket(session));
            sessionRegistry.register(session.getId(), realtimeSession);
            synchronized (openSockets) {
                ScheduledFuture<?> waiting = openSockets.get(session.getId());
                if (waiting != null) waiting.cancel(false);
            }
            AgentRuntime runtime = agentRuntimeFactory.createRuntime();
            realtimeSession.setAgentRuntime(runtime);
            if (root.has("testCaseId")) {
                String label = root.get("testCaseId").asText();
                if (label.matches("[A-Za-z0-9_-]{1,64}")) runtime.setTestCaseId(label);
            }
            runtime.initialize(session.getId(), config, realtimeSession);
            RealtimeSession activeSession = realtimeSession;
            realtimeSession.setDeadline(deadlines.schedule(() -> {
                try {
                    runtime.terminateSession("session_duration_limit", "This voice session reached its time limit.");
                } finally {
                    activeSession.closeSession();
                }
            },
                    Math.max(0, expiresAt - System.nanoTime()), TimeUnit.NANOSECONDS));
            runtime.startSession();

            ObjectNode response = objectMapper.createObjectNode();
            response.put("event", "session.started");
            response.put("sessionId", session.getId());
            response.put("agentId", agentIdStr);
            realtimeSession.sendControlMessage(response.toString());
        } catch (Exception failure) {
            log.warn("Voice startup failed type={}", failure.getClass().getSimpleName());
            if (realtimeSession != null) {
                realtimeSession.sendError("session_start_failed", "Could not start the voice session.");
                realtimeSession.closeSession();
            } else {
                closeTransport(session);
            }
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) throws Exception {
        if (!accessIsActive(session)) return;
        RealtimeSession realtimeSession = sessionRegistry.get(session.getId()).orElse(null);
        if (realtimeSession == null) {
            sendError(session, "uninitialized", "Cannot process audio before session.start");
            return;
        }

        int payloadLength = message.getPayloadLength();
        if (payloadLength > MAX_BINARY_PAYLOAD_SIZE) {
            sendError(session, "oversized_frame", "Binary frame exceeds max size of " + MAX_BINARY_PAYLOAD_SIZE);
            return;
        }

        realtimeSession.incrementReceivedFrames(payloadLength);

        // Phase 1E: Pass audio to STT Provider
        AgentRuntime runtime = realtimeSession.getAgentRuntime();
        if (runtime != null && !runtime.hasFatalSttFailure()) {
            var provider = runtime.getSttProvider();
            if (provider == null) return;
            byte[] pcmData = new byte[message.getPayload().remaining()];
            message.getPayload().get(pcmData);
            message.getPayload().rewind();
            provider.onAudioFrame(pcmData);
            realtimeSession.recordAudioForwarded(pcmData.length);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        synchronized (session) {
            sessionRegistry.get(session.getId()).ifPresent(RealtimeSession::closeSession);
            releaseSocket(session);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        synchronized (session) {
            var running = sessionRegistry.get(session.getId());
            if (running.isPresent()) running.get().closeSession();
            else closeTransport(session);
        }
    }

    private void closeTransport(WebSocketSession session) {
        try {
            if (session.isOpen()) session.close(CloseStatus.POLICY_VIOLATION);
        } catch (IOException | RuntimeException failure) {
            log.warn("Voice socket close failed type={}", failure.getClass().getSimpleName());
        } finally {
            releaseSocket(session);
        }
    }

    private void releaseSocket(WebSocketSession session) {
        var attributes = session.getAttributes();
        if (attributes.get(PrivateAccessSession.ATTRIBUTE) instanceof PrivateAccessSession access
                && attributes.remove(ACCESS_CLOSE_LISTENER) instanceof Runnable listener) {
            access.removeListener(listener);
        }
        sessionRegistry.remove(session.getId());
        synchronized (openSockets) {
            ScheduledFuture<?> waiting = openSockets.remove(session.getId());
            if (waiting != null) waiting.cancel(false);
        }
    }

    @PreDestroy
    void stopDeadlineScheduler() {
        deadlines.shutdownNow();
    }

    private void sendError(WebSocketSession session, String code, String message) throws IOException {
        var running = sessionRegistry.get(session.getId());
        if (running.isPresent()) {
            running.get().sendError(code, message);
            return;
        }
        ObjectNode errorNode = objectMapper.createObjectNode();
        errorNode.put("event", "error");
        errorNode.put("code", code);
        errorNode.put("message", message);
        if (session.isOpen()) {
            session.sendMessage(new TextMessage(errorNode.toString()));
        }
    }
}
