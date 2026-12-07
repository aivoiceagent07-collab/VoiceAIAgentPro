package com.voiceai.contact.domain.provider.service;

import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;

import com.voiceai.contact.domain.provider.dto.ProviderCapabilityResponse;
import com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for ProviderCapabilityService model registry.
 *
 * Key requirements:
 * 1. Stale/deprecated Groq models are NOT in the verified list.
 * 2. Current Groq models ARE in the verified list.
 * 3. llmModels field is included in getCapabilities() response.
 * 4. isValidLlmModel() correctly distinguishes valid vs. invalid models.
 */
class ProviderCapabilityServiceTest {

    private ProviderCapabilityService service;

    @BeforeEach
    void setUp() {
        service = new ProviderCapabilityService(new LlmProviderSettings(
                "groq", "", "", "", ""));
    }

    @Test
    void testStaleGroqModelsAreNotValidated() {
        // These were the old model IDs that caused HTTP 404 from Groq
        assertFalse(service.isValidLlmModel("llama-3.1-8b-instant"),
                "Deprecated model 'llama-3.1-8b-instant' should not be valid");
        assertFalse(service.isValidLlmModel("llama-3.3-70b-versatile"),
                "Deprecated model 'llama-3.3-70b-versatile' should not be valid");
        assertFalse(service.isValidLlmModel("mixtral-8x7b-32768"),
                "Deprecated model 'mixtral-8x7b-32768' should not be valid");
        assertFalse(service.isValidLlmModel("gemma2-9b-it"),
                "Deprecated model 'gemma2-9b-it' should not be valid");
        assertFalse(service.isValidLlmModel(null),
                "null model should not be valid");
        assertFalse(service.isValidLlmModel(""),
                "Empty model should not be valid");
    }

    @Test
    void testCurrentGroqModelsAreValid() {
        // Models confirmed available on 2026-08-26 via GET https://api.groq.com/openai/v1/models
        assertTrue(service.isValidLlmModel("groq/compound-mini"),
                "groq/compound-mini should be a valid model");
        assertTrue(service.isValidLlmModel("groq/compound"),
                "groq/compound should be a valid model");
    }

    @Test
    void testGetCapabilitiesIncludesLlmModels() {
        ProviderCapabilityResponse response = service.getCapabilities();
        assertNotNull(response.llmModels(), "llmModels must not be null in capabilities response");
        assertFalse(response.llmModels().isEmpty(), "llmModels must not be empty");
        assertTrue(response.llmModels().contains("groq/compound-mini"),
                "groq/compound-mini must appear in capabilities llmModels");
    }

    @Test
    void testGetCapabilitiesForLanguageIncludesLlmModels() {
        ProviderCapabilityResponse response = service.getCapabilitiesForLanguage("en-IN");
        assertNotNull(response.llmModels());
        assertFalse(response.llmModels().isEmpty());
    }

    @Test
    void openRouterOffersOnlyTheConfiguredModelAndRequiresAnExplicitSaveForLegacyModels() {
        ProviderCapabilityService openRouter = new ProviderCapabilityService(new LlmProviderSettings(
                "openrouter", "", "https://openrouter.ai/api/v1", "openai/gpt-4o", ""));

        assertEquals(List.of("openai/gpt-4o"), openRouter.getCapabilities().llmModels());
        assertEquals("openai/gpt-4o", openRouter.resolveLlmModel(null));
        assertEquals("openai/gpt-4o", openRouter.resolveLlmModel("openai/gpt-4o"));
        assertThrows(InvalidProviderCapabilityException.class,
                () -> openRouter.resolveLlmModel("llama-3.3-70b-versatile"));
        assertThrows(InvalidProviderCapabilityException.class,
                () -> openRouter.resolveLlmModel("openai/gpt-oss-120b"));
    }

    @Test
    void testModelListAndDropdownConsistency() {
        // All models returned by getCapabilities() must pass isValidLlmModel()
        List<String> capabilityModels = service.getCapabilities().llmModels();
        for (String model : capabilityModels) {
            assertTrue(service.isValidLlmModel(model),
                    "Model '" + model + "' from capabilities response should pass isValidLlmModel()");
        }

        // All models from getVerifiedLlmModels() should be present in capabilities response
        List<String> verifiedModels = service.getVerifiedLlmModels();
        for (String model : verifiedModels) {
            assertTrue(capabilityModels.contains(model),
                    "Verified model '" + model + "' should appear in capabilities response");
        }
    }

    @Test
    void testVoiceCatalogIntegrity() {
        ProviderCapabilityResponse response = service.getCapabilities();
        assertNotNull(response.voices(), "Voices list must not be null");
        assertFalse(response.voices().isEmpty(), "Voices list must not be empty");

        long hiCount = response.voices().stream().filter(v -> "hi-IN".equals(v.language())).count();
        long enCount = response.voices().stream().filter(v -> "en-IN".equals(v.language())).count();
        long enhiCount = response.voices().stream().filter(v -> "enhi".equals(v.language())).count();

        // Assert we have at least the expected number of voices from v4 and v3
        assertTrue(hiCount >= 116, "Should have at least 116 Hindi voices");
        assertTrue(enCount >= 62, "Should have at least 62 English voices");
        assertTrue(enhiCount >= 13, "Should have at least 13 enhi voices");

        // Verify duplicate IDs do not exist
        long uniqueIds = response.voices().stream().map(com.voiceai.contact.domain.provider.dto.VoiceDto::voiceId).distinct().count();
        assertEquals(response.voices().size(), uniqueIds, "All voice IDs should be unique");
    }

    @Test
    void testModelSpecificFiltering() {
        // v3 TTS should only allow old voices without underscores
        assertTrue(service.isValidCombination("en-IN", "saaras:v4", "bulbul:v3", "aditya", "groq/compound"), "bulbul:v3 with classic voice should be valid");
        assertFalse(service.isValidCombination("hi-IN", "saaras:v4", "bulbul:v3", "aditya_hi_sales", "groq/compound"), "bulbul:v3 with v4 voice should be invalid");

        // v4-flash should allow v4 voices
        assertTrue(service.isValidCombination("hi-IN", "saaras:v4", "bulbul:v4-flash", "aditya_hi_sales", "groq/compound"), "bulbul:v4-flash with v4 voice should be valid");
        assertFalse(service.isValidCombination("en-IN", "saaras:v4", "bulbul:v4-flash", "aditya", "groq/compound"), "bulbul:v4-flash with classic voice should be invalid");
    }
}
