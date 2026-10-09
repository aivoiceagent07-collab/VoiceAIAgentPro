package com.voiceai.contact.domain.agent.dto;

import java.util.UUID;
import java.time.LocalDateTime;

public class AgentConfigDto {
    private UUID id;
    private UUID agentId;
    private String language;
    private String sttModel;
    private String ttsModel;
    private String voiceId;
    private String llmModel;
    private Double llmTemperature;
    private String systemPrompt;
    private String openingGreeting;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getAgentId() { return agentId; }
    public void setAgentId(UUID agentId) { this.agentId = agentId; }
    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }
    public String getSttModel() { return sttModel; }
    public void setSttModel(String sttModel) { this.sttModel = sttModel; }
    public String getTtsModel() { return ttsModel; }
    public void setTtsModel(String ttsModel) { this.ttsModel = ttsModel; }
    public String getVoiceId() { return voiceId; }
    public void setVoiceId(String voiceId) { this.voiceId = voiceId; }
    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }
    public Double getLlmTemperature() { return llmTemperature; }
    public void setLlmTemperature(Double llmTemperature) { this.llmTemperature = llmTemperature; }
    public String getSystemPrompt() { return systemPrompt; }
    public void setSystemPrompt(String systemPrompt) { this.systemPrompt = systemPrompt; }
    public String getOpeningGreeting() { return openingGreeting; }
    public void setOpeningGreeting(String openingGreeting) { this.openingGreeting = openingGreeting; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
