package com.voiceai.contact.domain.realtime.runtime;

import java.util.UUID;
import java.util.List;

/**
 * Immutable configuration for an Agent during a Realtime session.
 * This class serves as the boundary between the JPA persistence layer and the realtime runtime.
 */
public record AgentRuntimeConfig(
        UUID agentId,
        String language,
        String sttModel,
        String ttsModel,
        String voiceId,
        String llmModel,
        Double llmTemperature,
        String systemPrompt,
        String openingGreeting,
        List<String> knowledgeBaseContexts
) {}
