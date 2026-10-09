package com.voiceai.contact.domain.agent.service;

import com.voiceai.contact.domain.agent.dto.AgentCreateRequest;
import com.voiceai.contact.domain.agent.dto.AgentResponseDto;
import com.voiceai.contact.domain.agent.entity.AgentConfigEntity;
import com.voiceai.contact.domain.agent.entity.AgentEntity;
import com.voiceai.contact.domain.agent.repository.AgentConfigRepository;
import com.voiceai.contact.domain.agent.repository.AgentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentServiceTest {

    private AgentRepository agentRepository;
    private AgentConfigRepository agentConfigRepository;
    private ProviderCapabilityService capabilityService;
    private AgentService agentService;

    @BeforeEach
    void setUp() {
        agentRepository = mock(AgentRepository.class);
        agentConfigRepository = mock(AgentConfigRepository.class);
        capabilityService = mock(ProviderCapabilityService.class);
        agentService = new AgentService(agentRepository, agentConfigRepository, capabilityService);
        
        // Mock valid combinations by default
        when(capabilityService.isValidCombination(anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(true);
        when(capabilityService.getDefaultVoiceForLanguage("en-IN")).thenReturn("aditya");
    }

    @Test
    void testCreateAgent() {
        AgentCreateRequest req = new AgentCreateRequest();
        req.setName("Test Agent");
        req.setDescription("Desc");

        AgentEntity savedEntity = new AgentEntity();
        savedEntity.setId(UUID.randomUUID());
        savedEntity.setName("Test Agent");
        savedEntity.setDescription("Desc");
        savedEntity.setStatus("DRAFT");
        
        when(agentRepository.save(any(AgentEntity.class))).thenReturn(savedEntity);

        AgentResponseDto res = agentService.createAgent(req);

        assertNotNull(res);
        assertEquals("Test Agent", res.getName());
        assertEquals("DRAFT", res.getStatus());
        
        ArgumentCaptor<AgentConfigEntity> configCaptor = ArgumentCaptor.forClass(AgentConfigEntity.class);
        verify(agentConfigRepository).save(configCaptor.capture());
        
        AgentConfigEntity savedConfig = configCaptor.getValue();
        assertEquals("en-IN", savedConfig.getLanguage());
        assertEquals("saaras:v3-realtime", savedConfig.getSttModel());
        assertEquals("bulbul:v3", savedConfig.getTtsModel());
        assertEquals("llama-3.3-70b-versatile", savedConfig.getLlmModel());
        assertEquals("aditya", savedConfig.getVoiceId());
    }

    @Test
    void testUpdateConfigInvalidCapability() {
        AgentEntity agent = new AgentEntity();
        agent.setId(UUID.randomUUID());

        AgentConfigEntity existingConfig = new AgentConfigEntity();
        existingConfig.setAgent(agent);
        existingConfig.setId(UUID.randomUUID());
        existingConfig.setLanguage("en-IN");
        existingConfig.setSttModel("saaras:v3-realtime");
        existingConfig.setTtsModel("bulbul:v3");
        existingConfig.setVoiceId("aravind");
        existingConfig.setLlmModel("llama-3.3-70b-versatile");

        when(agentConfigRepository.findByAgentId(agent.getId())).thenReturn(java.util.Optional.of(existingConfig));
        doThrow(new InvalidProviderCapabilityException("Invalid provider capability combination provided."))
            .when(capabilityService).validateCombination(anyString(), anyString(), anyString(), anyString(), anyString());

        com.voiceai.contact.domain.agent.dto.AgentConfigDto request = new com.voiceai.contact.domain.agent.dto.AgentConfigDto();
        request.setLanguage("en-IN");
        request.setSttModel("invalid-model");

        assertThrows(InvalidProviderCapabilityException.class, () -> {
            agentService.updateConfig(agent.getId(), request);
        });
    }
}
