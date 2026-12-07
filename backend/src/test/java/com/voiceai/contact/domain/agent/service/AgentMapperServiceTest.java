package com.voiceai.contact.domain.agent.service;

import com.voiceai.contact.domain.realtime.provider.config.LlmProviderSettings;

import com.voiceai.contact.domain.agent.entity.AgentConfigEntity;
import com.voiceai.contact.domain.agent.entity.AgentEntity;
import com.voiceai.contact.domain.agent.repository.AgentConfigRepository;
import com.voiceai.contact.domain.agent.repository.AgentRepository;
import com.voiceai.contact.domain.knowledge.entity.KnowledgeDocumentEntity;
import com.voiceai.contact.domain.knowledge.repository.KnowledgeDocumentRepository;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentMapperServiceTest {

    private AgentRepository agentRepository;
    private AgentConfigRepository agentConfigRepository;
    private KnowledgeDocumentRepository knowledgeDocumentRepository;
    private ProviderCapabilityService capabilityService;
    private AgentMapperService mapperService;

    @BeforeEach
    void setUp() {
        agentRepository = mock(AgentRepository.class);
        agentConfigRepository = mock(AgentConfigRepository.class);
        knowledgeDocumentRepository = mock(KnowledgeDocumentRepository.class);
        capabilityService = new ProviderCapabilityService(new LlmProviderSettings(
                "groq", "", "", "", "")); // Real service is safe to use as it contains pure static logic
        mapperService = new AgentMapperService(agentRepository, agentConfigRepository, knowledgeDocumentRepository, capabilityService);
    }

    @Test
    void testGetRuntimeConfig_ValidVoicePreserved() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setLanguage("en-IN");
        config.setVoiceId("aditya");
        config.setLlmModel("groq/compound-mini");
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals("aditya", runtimeConfig.voiceId());
        assertEquals("groq/compound-mini", runtimeConfig.llmModel());
    }

    @Test
    void testGetRuntimeConfig_StaleInvalidVoiceNormalized() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setLanguage("en-IN");
        config.setVoiceId("aravind"); // Invalid stale voice
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals(capabilityService.getDefaultVoiceForLanguage("en-IN"), runtimeConfig.voiceId());
    }

    @Test
    void testGetRuntimeConfig_InvalidLegacyVoiceNormalized() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setLanguage("hi-IN");
        config.setVoiceId("smriti"); // Invalid legacy voice
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals(capabilityService.getDefaultVoiceForLanguage("hi-IN"), runtimeConfig.voiceId());
    }

    @Test
    void testGetRuntimeConfig_InvalidLlmNormalized() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setLlmModel("fake-model-123");
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals(capabilityService.getDefaultLlmModel(), runtimeConfig.llmModel());
    }

    @Test
    void testGetRuntimeConfig_NullValuesPreservedGracefully() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setLanguage(null);
        config.setVoiceId(null);
        config.setLlmModel(null);
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals("en-IN", runtimeConfig.language()); // null language falls back to en-IN
        assertEquals(capabilityService.getDefaultVoiceForLanguage("en-IN"), runtimeConfig.voiceId());
        assertEquals(capabilityService.getDefaultLlmModel(), runtimeConfig.llmModel());
    }

    @Test
    void testGetRuntimeConfig_GreetingMapped() {
        UUID agentId = UUID.randomUUID();
        AgentEntity agent = new AgentEntity(); agent.setId(agentId);
        AgentConfigEntity config = new AgentConfigEntity();
        config.setOpeningGreeting("Welcome to test clinic.");
        
        when(agentRepository.findById(agentId)).thenReturn(Optional.of(agent));
        when(agentConfigRepository.findByAgentId(agentId)).thenReturn(Optional.of(config));
        
        AgentRuntimeConfig runtimeConfig = mapperService.getRuntimeConfig(agentId);
        
        assertEquals("Welcome to test clinic.", runtimeConfig.openingGreeting());
    }
}
