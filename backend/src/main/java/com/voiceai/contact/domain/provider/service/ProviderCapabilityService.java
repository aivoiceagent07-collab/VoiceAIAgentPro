package com.voiceai.contact.domain.provider.service;

import com.voiceai.contact.domain.provider.dto.ProviderCapabilityResponse;
import com.voiceai.contact.domain.provider.dto.VoiceDto;
import com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException;
import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class ProviderCapabilityService {
    
    // Groq models currently available as of 2026-08-26 (verified via GET /openai/v1/models)
    // Source: https://api.groq.com/openai/v1/models
    private static final List<String> GROQ_LLM_MODELS = List.of(
            "groq/compound-mini",
            "groq/compound",
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "qwen/qwen3.6-27b",
            "qwen/qwen3.8-27b"
    );

    private final LlmProviderSettings llmSettings;

    public ProviderCapabilityService(LlmProviderSettings llmSettings) {
        this.llmSettings = llmSettings;
    }

    public ProviderCapabilityResponse getCapabilities() {
        return new ProviderCapabilityResponse(
                VoiceCatalog.VERIFIED_LANGUAGES,
                VoiceCatalog.VERIFIED_STT_MODELS,
                VoiceCatalog.VERIFIED_TTS_MODELS,
                VoiceCatalog.ALL_VOICES,
                getVerifiedLlmModels()
        );
    }
    
    public ProviderCapabilityResponse getCapabilitiesForLanguage(String language) {
        List<VoiceDto> filteredVoices = VoiceCatalog.ALL_VOICES.stream()
                .filter(v -> v.language().equals(language))
                .collect(Collectors.toList());
                
        return new ProviderCapabilityResponse(
                List.of(language),
                VoiceCatalog.VERIFIED_STT_MODELS,
                VoiceCatalog.VERIFIED_TTS_MODELS,
                filteredVoices,
                getVerifiedLlmModels()
        );
    }
    
    public String getDefaultVoiceForLanguage(String language) {
        if (language == null || language.isBlank()) return null;
        return VoiceCatalog.ALL_VOICES.stream()
                .filter(v -> v.language().equals(language))
                .map(VoiceDto::voiceId)
                .findFirst()
                .orElse(null);
    }
    
    public boolean isValidVoice(String language, String voiceId) {
        if (language == null || language.isBlank() || voiceId == null || voiceId.isBlank()) return false;
        return VoiceCatalog.ALL_VOICES.stream().anyMatch(v -> v.voiceId().equals(voiceId) && v.language().equals(language));
    }

    public boolean isValidLlmModel(String llmModel) {
        if (llmModel == null || llmModel.isBlank()) return false;
        return getVerifiedLlmModels().contains(llmModel);
    }

    public String getDefaultLlmModel() {
        return getVerifiedLlmModels().get(0);
    }

    public List<String> getVerifiedLlmModels() {
        return llmSettings.isOpenRouter() ? List.of(llmSettings.defaultModel()) : GROQ_LLM_MODELS;
    }

    public String resolveLlmModel(String savedModel) {
        if (isValidLlmModel(savedModel)) {
            return savedModel;
        }
        if (llmSettings.isOpenRouter() && savedModel != null && !savedModel.isBlank()) {
            throw new InvalidProviderCapabilityException("Select " + getDefaultLlmModel()
                    + " and save the agent configuration before starting this conversation.");
        }
        return getDefaultLlmModel();
    }

    public void validateCombination(String language, String sttModel, String ttsModel, String voiceId, String llmModel) {
        if (!VoiceCatalog.VERIFIED_LANGUAGES.contains(language)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Language '" + language + "' is not supported.");
        }
        if (!VoiceCatalog.VERIFIED_STT_MODELS.contains(sttModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("STT model '" + sttModel + "' is not supported.");
        }
        if (!VoiceCatalog.VERIFIED_TTS_MODELS.contains(ttsModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("TTS model '" + ttsModel + "' is not supported.");
        }
        if (!isValidLlmModel(llmModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("LLM model '" + llmModel + "' is not supported.");
        }
        
        if ("bulbul:v3".equals(ttsModel) && !VoiceCatalog.BULBUL_V3_VOICES.contains(voiceId)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Voice '" + voiceId + "' is not supported by TTS model 'bulbul:v3'.");
        }
        if ("bulbul:v4-flash".equals(ttsModel) && VoiceCatalog.BULBUL_V3_VOICES.contains(voiceId) && !VoiceCatalog.ALL_VOICES.stream().anyMatch(v -> v.voiceId().equals(voiceId) && v.voiceId().contains("_"))) {
             // Only v4 voices should be valid for v4 model
             throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Voice '" + voiceId + "' is not supported by TTS model 'bulbul:v4-flash'.");
        }
        
        boolean validVoiceForLanguage = VoiceCatalog.ALL_VOICES.stream().anyMatch(v -> v.voiceId().equals(voiceId) && v.language().equals(language));
        if (!validVoiceForLanguage && !"bulbul:v3".equals(ttsModel)) {
            // Only throw generic if it's not a bulbul:v3 specific error, to let the above take precedence.
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Voice '" + voiceId + "' is not valid for language '" + language + "'.");
        }
    }
    
    public boolean isValidCombination(String language, String sttModel, String ttsModel, String voiceId, String llmModel) {
        try {
            validateCombination(language, sttModel, ttsModel, voiceId, llmModel);
            return true;
        } catch (com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException e) {
            return false;
        }
    }
}
