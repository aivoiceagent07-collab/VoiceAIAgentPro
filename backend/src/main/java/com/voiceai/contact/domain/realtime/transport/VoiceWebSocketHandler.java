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
    private static final int MAX_BINARY_PAYLOAD_SIZE = 32000; // 32KB max for a single audio frame

    private final AgentMapperService agentMapperService;
    private final RealtimeSessionRegistry sessionRegistry;
    private final ObjectMapper objectMapper;
    private final AgentRuntimeFactory agentRuntimeFactory;
    private final ProviderCapabilityService providerCapabilityService;

    public VoiceWebSocketHandler(AgentMapperService agentMapperService, RealtimeSessionRegistry sessionRegistry, ObjectMapper objectMapper, AgentRuntimeFactory agentRuntimeFactory, ProviderCapabilityService providerCapabilityService) {
        this.agentMapperService = agentMapperService;
        this.sessionRegistry = sessionRegistry;
        this.objectMapper = objectMapper;
        this.agentRuntimeFactory = agentRuntimeFactory;
        this.providerCapabilityService = providerCapabilityService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        log.info("WebSocket connection established: {}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try {
            JsonNode root = objectMapper.readTree(message.getPayload());
            if (!root.has("event")) {
                sendError(session, "invalid_json", "Missing 'event' field");
                return;
            }

            String eventType = root.get("event").asText();
            if ("session.start".equals(eventType)) {
                handleSessionStart(session, root);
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
                sendError(session, "unsupported_event", "Unsupported event type: " + eventType);
            }
        } catch (Exception e) {
            log.warn("Malformed JSON received", e);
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

        RealtimeSession realtimeSession = new RealtimeSession(session, agentIdStr, config);
        
        // Warn if the persisted LLM model is no longer in the verified list
        if (config.llmModel() != null && !providerCapabilityService.isValidLlmModel(config.llmModel())) {
            log.warn("[SessionStart] Agent {} has stale/unsupported LLM model: '{}'. " +
                     "This will likely cause a 404 from the LLM provider. " +
                     "Valid models: {}", 
                     agentIdStr, config.llmModel(), providerCapabilityService.getVerifiedLlmModels());
        }
        
        AgentRuntime agentRuntime = agentRuntimeFactory.createRuntime();
        if (root.has("testCaseId")) {
            agentRuntime.setTestCaseId(root.get("testCaseId").asText());
        }
        agentRuntime.initialize(session.getId(), config, realtimeSession);
        agentRuntime.startSession();
        realtimeSession.setAgentRuntime(agentRuntime);
        
        sessionRegistry.register(session.getId(), realtimeSession);

        ObjectNode response = objectMapper.createObjectNode();
        response.put("event", "session.started");
        response.put("sessionId", session.getId());
        response.put("agentId", agentIdStr);
        session.sendMessage(new TextMessage(response.toString()));
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) throws Exception {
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
            byte[] pcmData = new byte[message.getPayload().remaining()];
            message.getPayload().get(pcmData);
            // reset position to let the echo below read it again
            message.getPayload().rewind();
            runtime.getSttProvider().onAudioFrame(pcmData);
            realtimeSession.recordAudioForwarded(pcmData.length);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        log.error("[INSTRUMENT_WS] Backend observed WebSocket connection closed: {}, status: {}", session.getId(), status, new Exception("Stack Trace"));
        sessionRegistry.get(session.getId()).ifPresent(realtimeSession -> {
            if (realtimeSession.getAgentRuntime() != null) {
                realtimeSession.getAgentRuntime().onSessionClosed();
            }
            realtimeSession.closeSession();
            realtimeSession.logFinalForwardingSummary();
        });
        sessionRegistry.remove(session.getId());
    }
    
    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        log.error("Transport error on session: " + session.getId(), exception);
        // Do not aggressively close, allow standard disconnect if it's recoverable, or rely on afterConnectionClosed
    }

    private void sendError(WebSocketSession session, String code, String message) throws IOException {
        ObjectNode errorNode = objectMapper.createObjectNode();
        errorNode.put("event", "error");
        errorNode.put("code", code);
        errorNode.put("message", message);
        if (session.isOpen()) {
            session.sendMessage(new TextMessage(errorNode.toString()));
        }
    }
}
