package com.voiceai.contact.domain.agent.service;

import com.voiceai.contact.domain.agent.dto.AgentCreateRequest;
import com.voiceai.contact.domain.agent.dto.AgentResponseDto;
import com.voiceai.contact.domain.agent.dto.AgentConfigDto;
import com.voiceai.contact.domain.agent.entity.AgentConfigEntity;
import com.voiceai.contact.domain.agent.entity.AgentEntity;
import com.voiceai.contact.domain.agent.repository.AgentConfigRepository;
import com.voiceai.contact.domain.agent.repository.AgentRepository;
import com.voiceai.contact.domain.provider.exception.InvalidProviderCapabilityException;
import com.voiceai.contact.domain.provider.service.ProviderCapabilityService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AgentService {

    private final AgentRepository agentRepository;
    private final AgentConfigRepository agentConfigRepository;
    private final ProviderCapabilityService capabilityService;
    private final com.voiceai.contact.domain.realtime.transport.RealtimeSessionRegistry sessionRegistry;

    public AgentService(AgentRepository agentRepository, AgentConfigRepository agentConfigRepository, ProviderCapabilityService capabilityService, com.voiceai.contact.domain.realtime.transport.RealtimeSessionRegistry sessionRegistry) {
        this.agentRepository = agentRepository;
        this.agentConfigRepository = agentConfigRepository;
        this.capabilityService = capabilityService;
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional
    public AgentResponseDto createAgent(AgentCreateRequest request) {
        AgentEntity agent = new AgentEntity();
        agent.setName(request.getName());
        agent.setDescription(request.getDescription());
        agent.setStatus("DRAFT");
        
        // Save agent
        agent = agentRepository.save(agent);
        
        // Initialize default config
        AgentConfigEntity config = new AgentConfigEntity();
        config.setAgent(agent);
        config.setLanguage("en-IN");
        config.setSttModel("saaras:v3-realtime");
        config.setTtsModel("bulbul:v3");
        config.setVoiceId(capabilityService.getDefaultVoiceForLanguage("en-IN"));
        config.setLlmModel(capabilityService.getDefaultLlmModel());
        config.setLlmTemperature(0.7);
        config.setSystemPrompt("You are a helpful Voice AI assistant participating in a real-time voice call. You can hear the user and the user can hear you. Always respond conversationally and concisely as if speaking aloud. If the user speaks in Hindi, respond in Hindi. Never say you can only read text.");
        
        agentConfigRepository.save(config);
        
        return mapToDto(agent);
    }
    
    @Transactional(readOnly = true)
    public List<AgentResponseDto> getAllAgents() {
        return agentRepository.findAll().stream()
                .map(this::mapToDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public AgentResponseDto getAgent(UUID id) {
        return agentRepository.findById(id)
                .map(this::mapToDto)
                .orElseThrow(() -> new IllegalArgumentException("Agent not found"));
    }

    @Transactional
    public void deleteAgent(UUID id) {
        AgentEntity agent = agentRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Agent not found"));

        if (sessionRegistry.hasActiveSessionsForAgent(id.toString())) {
            throw new IllegalStateException("Cannot delete agent with active realtime sessions");
        }

        agentRepository.delete(agent);
    }

    @Transactional(readOnly = true)
    public AgentConfigDto getConfig(UUID agentId) {
        return agentConfigRepository.findByAgentId(agentId)
                .map(this::mapConfigToDto)
                .orElseThrow(() -> new IllegalArgumentException("Config not found"));
    }

    @Transactional
    public AgentConfigDto updateConfig(UUID agentId, AgentConfigDto request) {
        AgentConfigEntity config = agentConfigRepository.findByAgentId(agentId)
                .orElseThrow(() -> new IllegalArgumentException("Config not found"));
        
        if (request.getLanguage() != null) config.setLanguage(request.getLanguage());
        if (request.getSttModel() != null) config.setSttModel(request.getSttModel());
        if (request.getTtsModel() != null) config.setTtsModel(request.getTtsModel());
        if (request.getVoiceId() != null) config.setVoiceId(request.getVoiceId());
        if (request.getLlmModel() != null) config.setLlmModel(request.getLlmModel());
        if (request.getLlmTemperature() != null) config.setLlmTemperature(request.getLlmTemperature());
        if (request.getSystemPrompt() != null) config.setSystemPrompt(request.getSystemPrompt());
        if (request.getOpeningGreeting() != null) config.setOpeningGreeting(request.getOpeningGreeting());

        if (config.getLanguage() != null && config.getSttModel() != null && config.getTtsModel() != null && config.getVoiceId() != null && config.getLlmModel() != null) {
            capabilityService.validateCombination(config.getLanguage(), config.getSttModel(), config.getTtsModel(), config.getVoiceId(), config.getLlmModel());
        }

        agentConfigRepository.save(config);
        return mapConfigToDto(config);
    }

    private AgentConfigDto mapConfigToDto(AgentConfigEntity entity) {
        AgentConfigDto dto = new AgentConfigDto();
        dto.setId(entity.getId());
        dto.setAgentId(entity.getAgent().getId());
        dto.setLanguage(entity.getLanguage());
        dto.setSttModel(entity.getSttModel());
        dto.setTtsModel(entity.getTtsModel());
        dto.setVoiceId(entity.getVoiceId());
        dto.setLlmModel(entity.getLlmModel());
        dto.setLlmTemperature(entity.getLlmTemperature());
        dto.setSystemPrompt(entity.getSystemPrompt());
        dto.setOpeningGreeting(entity.getOpeningGreeting());
        dto.setCreatedAt(entity.getCreatedAt());
        dto.setUpdatedAt(entity.getUpdatedAt());
        return dto;
    }

    private AgentResponseDto mapToDto(AgentEntity entity) {
        AgentResponseDto dto = new AgentResponseDto();
        dto.setId(entity.getId());
        dto.setName(entity.getName());
        dto.setDescription(entity.getDescription());
        dto.setStatus(entity.getStatus());
        dto.setCreatedAt(entity.getCreatedAt());
        dto.setUpdatedAt(entity.getUpdatedAt());
        return dto;
    }
}
