package com.voiceai.contact.domain.provider.service;

import com.voiceai.contact.domain.provider.dto.ProviderCapabilityResponse;
import com.voiceai.contact.domain.provider.dto.VoiceDto;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class ProviderCapabilityService {
    
    // We hardcode the officially verified capabilities here.
    // Source: Sarvam AI Docs, verified on 2026-08-25
    private static final List<String> VERIFIED_LANGUAGES = List.of(
            "hi-IN", "en-IN", "ta-IN", "bn-IN"
    );
    
    private static final List<String> VERIFIED_STT_MODELS = List.of(
            "saaras:v3-realtime"
    );
    
    private static final List<String> VERIFIED_TTS_MODELS = List.of(
            "bulbul:v3", "bulbul:v2"
    );
    
    private static final List<String> BULBUL_V3_VOICES = List.of(
            "aditya", "ritu", "ashutosh", "priya", "neha", "rahul", "pooja", "rohan",
            "simran", "kavya", "amit", "dev", "ishita", "shreya", "ratan", "varun",
            "manan", "sumit", "roopa", "kabir", "aayan", "shubh", "advait", "anand",
            "tanya", "tarun", "sunny", "mani", "gokul", "vijay", "shruti", "suhani",
            "mohit", "kavitha", "rehan", "soham", "rupali"
    );
    
    private static final List<VoiceDto> VERIFIED_VOICES = List.of(
            new VoiceDto("shubh", "Shubh", "hi-IN"),
            new VoiceDto("aditya", "Aditya", "en-IN"),
            new VoiceDto("ritu", "Ritu", "hi-IN"),
            new VoiceDto("roopa", "Roopa", "ta-IN")
    );
    
    // Groq models currently available as of 2026-08-26 (verified via GET /openai/v1/models)
    // Source: https://api.groq.com/openai/v1/models
    private static final List<String> VERIFIED_LLM_MODELS = List.of(
            "groq/compound-mini",
            "groq/compound",
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "qwen/qwen3.6-27b",
            "qwen/qwen3.8-27b"
    );

    public ProviderCapabilityResponse getCapabilities() {
        return new ProviderCapabilityResponse(
                VERIFIED_LANGUAGES,
                VERIFIED_STT_MODELS,
                VERIFIED_TTS_MODELS,
                VERIFIED_VOICES,
                VERIFIED_LLM_MODELS
        );
    }
    
    public ProviderCapabilityResponse getCapabilitiesForLanguage(String language) {
        List<VoiceDto> filteredVoices = VERIFIED_VOICES.stream()
                .filter(v -> v.language().equals(language))
                .collect(Collectors.toList());
                
        return new ProviderCapabilityResponse(
                List.of(language),
                VERIFIED_STT_MODELS,
                VERIFIED_TTS_MODELS,
                filteredVoices,
                VERIFIED_LLM_MODELS
        );
    }
    
    public String getDefaultVoiceForLanguage(String language) {
        if (language == null || language.isBlank()) return null;
        return VERIFIED_VOICES.stream()
                .filter(v -> v.language().equals(language))
                .map(VoiceDto::voiceId)
                .findFirst()
                .orElse(null);
    }
    
    public boolean isValidVoice(String language, String voiceId) {
        if (language == null || language.isBlank() || voiceId == null || voiceId.isBlank()) return false;
        return VERIFIED_VOICES.stream().anyMatch(v -> v.voiceId().equals(voiceId) && v.language().equals(language));
    }

    public boolean isValidLlmModel(String llmModel) {
        if (llmModel == null || llmModel.isBlank()) return false;
        return VERIFIED_LLM_MODELS.contains(llmModel);
    }

    public String getDefaultLlmModel() {
        return VERIFIED_LLM_MODELS.get(0);
    }

    public List<String> getVerifiedLlmModels() {
        return VERIFIED_LLM_MODELS;
    }

    public void validateCombination(String language, String sttModel, String ttsModel, String voiceId, String llmModel) {
        if (!VERIFIED_LANGUAGES.contains(language)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Language '" + language + "' is not supported.");
        }
        if (!VERIFIED_STT_MODELS.contains(sttModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("STT model '" + sttModel + "' is not supported.");
        }
        if (!VERIFIED_TTS_MODELS.contains(ttsModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("TTS model '" + ttsModel + "' is not supported.");
        }
        if (!VERIFIED_LLM_MODELS.contains(llmModel)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("LLM model '" + llmModel + "' is not supported.");
        }
        
        if ("bulbul:v3".equals(ttsModel) && !BULBUL_V3_VOICES.contains(voiceId)) {
            throw new com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException("Voice '" + voiceId + "' is not supported by TTS model 'bulbul:v3'.");
        }
        
        boolean validVoiceForLanguage = VERIFIED_VOICES.stream().anyMatch(v -> v.voiceId().equals(voiceId) && v.language().equals(language));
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
