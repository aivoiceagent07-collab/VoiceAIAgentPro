package com.voiceai.contact.domain.realtime.provider.config;

public record LlmConfig(
    String model,
    Double temperature,
    String systemPrompt,
    Kind kind,
    String sessionId,
    String turnId
) {
    public enum Kind { CONVERSATION, CLASSIFIER, GREETING, LEGACY }

    public LlmConfig(String model, Double temperature, String systemPrompt) {
        this(model, temperature, systemPrompt, Kind.CONVERSATION, null, null);
    }
}
