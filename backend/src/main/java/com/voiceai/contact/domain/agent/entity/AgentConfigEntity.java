package com.voiceai.contact.domain.agent.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "agent_configs")
public class AgentConfigEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agent_id", nullable = false)
    private AgentEntity agent;

    @Column(nullable = false)
    private String language;

    @Column(name = "stt_model")
    private String sttModel;

    @Column(name = "tts_model")
    private String ttsModel;

    @Column(name = "voice_id")
    private String voiceId;

    @Column(name = "llm_model")
    private String llmModel;

    @Column(name = "llm_temperature")
    private Double llmTemperature;

    @Column(name = "system_prompt", columnDefinition = "TEXT")
    private String systemPrompt;

    @Column(name = "opening_greeting", columnDefinition = "TEXT")
    private String openingGreeting;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public AgentEntity getAgent() { return agent; }
    public void setAgent(AgentEntity agent) { this.agent = agent; }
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

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
