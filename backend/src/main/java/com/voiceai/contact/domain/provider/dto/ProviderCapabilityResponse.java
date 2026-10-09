package com.voiceai.contact.domain.provider.dto;

import java.util.List;

public record ProviderCapabilityResponse(
        List<String> languages,
        List<String> sttModels,
        List<String> ttsModels,
        List<VoiceDto> voices,
        List<String> llmModels
) {}
