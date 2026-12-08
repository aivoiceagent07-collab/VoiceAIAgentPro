package com.voiceai.contact.domain.realtime.transport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RealtimeSessionRegistry {
    
    private static final Logger log = LoggerFactory.getLogger(RealtimeSessionRegistry.class);
    private final ConcurrentHashMap<String, RealtimeSession> sessions = new ConcurrentHashMap<>();

    private final java.util.Set<String> reserved = new java.util.HashSet<>();

    public enum Admission { ACCEPTED, DUPLICATE, FULL }

    public synchronized Admission reserve(String socketId, int limit) {
        if (reserved.contains(socketId) || sessions.containsKey(socketId)) return Admission.DUPLICATE;
        if (reserved.size() >= limit) return Admission.FULL;
        reserved.add(socketId);
        return Admission.ACCEPTED;
    }

    public void register(String webSocketSessionId, RealtimeSession session) {
        sessions.put(webSocketSessionId, session);
        log.info("Registered realtime session. wsSessionId={}, agentId={}", webSocketSessionId, session.getAgentId());
    }

    public Optional<RealtimeSession> get(String webSocketSessionId) {
        return Optional.ofNullable(sessions.get(webSocketSessionId));
    }

    public synchronized void remove(String webSocketSessionId) {
        reserved.remove(webSocketSessionId);
        RealtimeSession session = sessions.remove(webSocketSessionId);
        if (session != null) {
            log.info("Removed realtime session. wsSessionId={}, sentFrames={}, receivedFrames={}", 
                webSocketSessionId, session.getSentFrames(), session.getReceivedFrames());
        }
    }

    public boolean hasActiveSessionsForAgent(String agentId) {
        return sessions.values().stream()
                .anyMatch(session -> session.getAgentId().equals(agentId));
    }
}
