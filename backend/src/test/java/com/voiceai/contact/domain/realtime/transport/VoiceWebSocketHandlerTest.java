package com.voiceai.contact.domain.realtime.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.agent.service.AgentMapperService;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockitoAnnotations;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class VoiceWebSocketHandlerTest {

    private AgentMapperService agentMapperService;
    private RealtimeSessionRegistry sessionRegistry;
    private ObjectMapper objectMapper;
    private AgentRuntimeFactory agentRuntimeFactory;
    private ProviderCapabilityService providerCapabilityService;
    private VoiceWebSocketHandler handler;
    private WebSocketSession webSocketSession;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        agentMapperService = mock(AgentMapperService.class);
        sessionRegistry = new RealtimeSessionRegistry();
        objectMapper = new ObjectMapper();
        agentRuntimeFactory = mock(AgentRuntimeFactory.class);
        providerCapabilityService = mock(ProviderCapabilityService.class);
        when(providerCapabilityService.isValidLlmModel(anyString())).thenReturn(true);
        when(providerCapabilityService.getVerifiedLlmModels()).thenReturn(List.of("groq/compound-mini", "groq/compound"));
        handler = new VoiceWebSocketHandler(agentMapperService, sessionRegistry, objectMapper, agentRuntimeFactory, providerCapabilityService);
        
        webSocketSession = mock(WebSocketSession.class);
        when(webSocketSession.getId()).thenReturn("ws-123");
        when(webSocketSession.isOpen()).thenReturn(true);
        
        com.voiceai.contact.domain.realtime.runtime.AgentRuntime mockRuntime = mock(com.voiceai.contact.domain.realtime.runtime.AgentRuntime.class);
        when(agentRuntimeFactory.createRuntime()).thenReturn(mockRuntime);
    }

    @Test
    void testSessionStart_Success() throws Exception {
        ObjectNode startMsg = objectMapper.createObjectNode();
        startMsg.put("event", "session.start");
        String agentId = java.util.UUID.randomUUID().toString();
        startMsg.put("agentId", agentId);
        
        AgentRuntimeConfig mockConfig = mock(AgentRuntimeConfig.class);
        when(agentMapperService.getRuntimeConfig(java.util.UUID.fromString(agentId))).thenReturn(mockConfig);

        handler.handleTextMessage(webSocketSession, new TextMessage(startMsg.toString()));

        Optional<RealtimeSession> sessionOpt = sessionRegistry.get("ws-123");
        assertTrue(sessionOpt.isPresent());
        assertEquals(agentId, sessionOpt.get().getAgentId());
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"session.started\""));
        assertTrue(response.contains("\"agentId\":\"" + agentId + "\""));
    }

    @Test
    void testSessionStart_MissingAgentId() throws Exception {
        ObjectNode startMsg = objectMapper.createObjectNode();
        startMsg.put("event", "session.start");
        
        handler.handleTextMessage(webSocketSession, new TextMessage(startMsg.toString()));

        assertTrue(sessionRegistry.get("ws-123").isEmpty());
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"missing_agent_id\""));
    }

    @Test
    void testSessionStart_InvalidAgentId() throws Exception {
        ObjectNode startMsg = objectMapper.createObjectNode();
        startMsg.put("event", "session.start");
        startMsg.put("agentId", "invalid-uuid");
        
        handler.handleTextMessage(webSocketSession, new TextMessage(startMsg.toString()));

        assertTrue(sessionRegistry.get("ws-123").isEmpty());
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"invalid_agent\""));
    }

    @Test
    void testSessionStart_Duplicate() throws Exception {
        ObjectNode startMsg = objectMapper.createObjectNode();
        startMsg.put("event", "session.start");
        String agentId = java.util.UUID.randomUUID().toString();
        startMsg.put("agentId", agentId);
        when(agentMapperService.getRuntimeConfig(java.util.UUID.fromString(agentId))).thenReturn(mock(AgentRuntimeConfig.class));

        handler.handleTextMessage(webSocketSession, new TextMessage(startMsg.toString()));
        handler.handleTextMessage(webSocketSession, new TextMessage(startMsg.toString()));

        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession, times(2)).sendMessage(captor.capture());
        
        String secondResponse = captor.getAllValues().get(1).getPayload();
        assertTrue(secondResponse.contains("\"event\":\"error\""));
        assertTrue(secondResponse.contains("\"code\":\"duplicate_start\""));
    }

    @Test
    void testMalformedJson() throws Exception {
        handler.handleTextMessage(webSocketSession, new TextMessage("not json"));
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"malformed_json\""));
    }
    
    @Test
    void testUnknownEvent() throws Exception {
        ObjectNode msg = objectMapper.createObjectNode();
        msg.put("event", "something_else");
        
        handler.handleTextMessage(webSocketSession, new TextMessage(msg.toString()));
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"unsupported_event\""));
    }

    @Test
    void testBinaryBeforeInitialization() throws Exception {
        handler.handleMessage(webSocketSession, new BinaryMessage(new byte[100]));
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"uninitialized\""));
    }

    @Test
    void testBinaryOversized() throws Exception {
        // Init session
        sessionRegistry.register("ws-123", new RealtimeSession(webSocketSession, "agent-1", mock(AgentRuntimeConfig.class)));
        
        byte[] largeData = new byte[33000]; // Exceeds 32000
        handler.handleMessage(webSocketSession, new BinaryMessage(largeData));
        
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(webSocketSession).sendMessage(captor.capture());
        
        String response = captor.getValue().getPayload();
        assertTrue(response.contains("\"event\":\"error\""));
        assertTrue(response.contains("\"code\":\"oversized_frame\""));
    }

    @Test
    void testBinaryForwarding() throws Exception {
        RealtimeSession rtSession = new RealtimeSession(webSocketSession, "agent-1", mock(AgentRuntimeConfig.class));
        com.voiceai.contact.domain.realtime.runtime.AgentRuntime mockRuntime = mock(com.voiceai.contact.domain.realtime.runtime.AgentRuntime.class);
        com.voiceai.contact.domain.realtime.provider.StreamingSttProvider mockStt = mock(com.voiceai.contact.domain.realtime.provider.StreamingSttProvider.class);
        when(mockRuntime.getSttProvider()).thenReturn(mockStt);
        rtSession.setAgentRuntime(mockRuntime);
        sessionRegistry.register("ws-123", rtSession);
        
        byte[] audioData = new byte[]{1, 2, 3, 4, 5};
        handler.handleMessage(webSocketSession, new BinaryMessage(audioData));
        
        verify(mockStt).onAudioFrame(audioData);
        
        assertEquals(1, rtSession.getReceivedFrames());
        assertEquals(5, rtSession.getReceivedBytes());
        // Echo is removed, so sent frames should be 0 here.
        assertEquals(0, rtSession.getSentFrames());
    }

    @Test
    void testDisconnectCleanup() throws Exception {
        sessionRegistry.register("ws-123", new RealtimeSession(webSocketSession, "agent-1", mock(AgentRuntimeConfig.class)));
        
        handler.afterConnectionClosed(webSocketSession, CloseStatus.NORMAL);
        
        assertTrue(sessionRegistry.get("ws-123").isEmpty());
    }
    @Test
    void admissionIsAtomicAndCleanupAllowsAnotherSession() throws Exception {
        var limits = new com.voiceai.contact.domain.realtime.runtime.VoiceLimits(3, 10, 1, 600, 30);
        handler = new VoiceWebSocketHandler(agentMapperService, sessionRegistry, objectMapper,
                agentRuntimeFactory, providerCapabilityService, limits);
        var secondSocket = mock(WebSocketSession.class);
        when(secondSocket.getId()).thenReturn("ws-second");
        when(secondSocket.isOpen()).thenReturn(true);
        var agentId = java.util.UUID.randomUUID();
        when(agentMapperService.getRuntimeConfig(agentId)).thenReturn(mock(AgentRuntimeConfig.class));
        var start = new TextMessage(objectMapper.createObjectNode().put("event", "session.start")
                .put("agentId", agentId.toString()).toString());
        try {
            java.util.concurrent.CompletableFuture.allOf(
                    java.util.concurrent.CompletableFuture.runAsync(() -> startUnchecked(webSocketSession, start)),
                    java.util.concurrent.CompletableFuture.runAsync(() -> startUnchecked(secondSocket, start))
            ).get(5, java.util.concurrent.TimeUnit.SECONDS);
            verify(agentRuntimeFactory, times(1)).createRuntime();
            boolean firstWon = sessionRegistry.get("ws-123").isPresent();
            var winner = firstWon ? webSocketSession : secondSocket;
            var loser = firstWon ? secondSocket : webSocketSession;
            doThrow(new java.io.IOException("fixture close failure")).when(winner).close(any());
            handler.handleTransportError(winner, new java.io.IOException("fixture"));
            handler.afterConnectionClosed(winner, CloseStatus.NORMAL);
            handler.handleTextMessage(loser, start);
            verify(agentRuntimeFactory, times(2)).createRuntime();
            handler.afterConnectionClosed(loser, CloseStatus.NORMAL);
        } finally {
            handler.stopDeadlineScheduler();
        }
    }

    @Test
    void durationExpiresAndStartupFailureDoesNotReserveSlot() throws Exception {
        var limits = new com.voiceai.contact.domain.realtime.runtime.VoiceLimits(3, 10, 1, 1, 30);
        handler = new VoiceWebSocketHandler(agentMapperService, sessionRegistry, objectMapper,
                agentRuntimeFactory, providerCapabilityService, limits);
        var runtime = mock(com.voiceai.contact.domain.realtime.runtime.AgentRuntime.class);
        when(agentRuntimeFactory.createRuntime()).thenThrow(new IllegalStateException("fixture")).thenReturn(runtime);
        var agentId = java.util.UUID.randomUUID();
        when(agentMapperService.getRuntimeConfig(agentId)).thenReturn(mock(AgentRuntimeConfig.class));
        var start = new TextMessage(objectMapper.createObjectNode().put("event", "session.start")
                .put("agentId", agentId.toString()).toString());
        try {
            handler.handleTextMessage(webSocketSession, start);
            assertTrue(sessionRegistry.get("ws-123").isEmpty());
            handler.handleTextMessage(webSocketSession, start);
            assertTrue(sessionRegistry.get("ws-123").isPresent());
            verify(runtime, timeout(2500)).terminateSession(eq("session_duration_limit"), anyString());
            verify(webSocketSession, timeout(2500).times(2)).close(any());
        } finally {
            handler.stopDeadlineScheduler();
        }
    }

    private void startUnchecked(WebSocketSession socket, TextMessage message) {
        try {
            handler.handleTextMessage(socket, message);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }
}
