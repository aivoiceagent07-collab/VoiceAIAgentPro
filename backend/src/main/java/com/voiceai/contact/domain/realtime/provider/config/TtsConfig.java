package com.voiceai.contact.domain.realtime.provider.config;

public record TtsConfig(
    String language,
    String voiceId,
    String model
) {}
