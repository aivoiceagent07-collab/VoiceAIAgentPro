package com.voiceai.contact.domain.realtime.provider.config;

public record LlmConfig(
    String model,
    Double temperature,
    String systemPrompt
) {}
