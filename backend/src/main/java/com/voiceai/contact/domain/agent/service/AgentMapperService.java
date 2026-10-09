package com.voiceai.contact.domain.agent.service;

import com.voiceai.contact.domain.agent.entity.AgentConfigEntity;
import com.voiceai.contact.domain.agent.entity.AgentEntity;
import com.voiceai.contact.domain.agent.repository.AgentConfigRepository;
import com.voiceai.contact.domain.agent.repository.AgentRepository;
import com.voiceai.contact.domain.knowledge.entity.KnowledgeDocumentEntity;
import com.voiceai.contact.domain.knowledge.repository.KnowledgeDocumentRepository;
import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AgentMapperService {

    private final AgentRepository agentRepository;
    private final AgentConfigRepository agentConfigRepository;
    private final KnowledgeDocumentRepository knowledgeDocumentRepository;
    private final com.voiceai.contact.domain.provider.service.ProviderCapabilityService capabilityService;

    public AgentMapperService(AgentRepository agentRepository, 
                              AgentConfigRepository agentConfigRepository, 
                              KnowledgeDocumentRepository knowledgeDocumentRepository,
                              com.voiceai.contact.domain.provider.service.ProviderCapabilityService capabilityService) {
        this.agentRepository = agentRepository;
        this.agentConfigRepository = agentConfigRepository;
        this.knowledgeDocumentRepository = knowledgeDocumentRepository;
        this.capabilityService = capabilityService;
    }

    public AgentRuntimeConfig getRuntimeConfig(UUID agentId) {
        AgentEntity agent = agentRepository.findById(agentId)
                .orElseThrow(() -> new IllegalArgumentException("Agent not found: " + agentId));
        
        AgentConfigEntity config = agentConfigRepository.findByAgentId(agentId)
                .orElseThrow(() -> new IllegalArgumentException("Agent Config not found: " + agentId));

        List<KnowledgeDocumentEntity> documents = knowledgeDocumentRepository.findByAgentId(agentId);
        List<String> knowledgeContexts = documents.stream()
                .map(KnowledgeDocumentEntity::getContent)
                .collect(Collectors.toList());

        String language = config.getLanguage();
        if (language == null || language.isBlank() || !capabilityService.getCapabilities().languages().contains(language)) {
            language = "en-IN";
        }
        
        String voiceId = config.getVoiceId();
        if (!capabilityService.isValidVoice(language, voiceId)) {
            voiceId = capabilityService.getDefaultVoiceForLanguage(language);
        }
        
        String llmModel = config.getLlmModel();
        if (!capabilityService.isValidLlmModel(llmModel)) {
            llmModel = capabilityService.getDefaultLlmModel();
        }

        return new AgentRuntimeConfig(
                agent.getId(),
                language,
                config.getSttModel(),
                config.getTtsModel(),
                voiceId,
                llmModel,
                config.getLlmTemperature(),
                config.getSystemPrompt(),
                config.getOpeningGreeting(),
                knowledgeContexts
        );
    }
}
