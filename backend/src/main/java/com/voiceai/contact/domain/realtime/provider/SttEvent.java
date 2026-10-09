package com.voiceai.contact.domain.realtime.provider;

public class SttEvent {
    private final String providerUtteranceId;
    private final String text;
    private final String eventType;
    private final Double confidence;

    public SttEvent(String providerUtteranceId, String text, String eventType, Double confidence) {
        this.providerUtteranceId = providerUtteranceId;
        this.text = text;
        this.eventType = eventType;
        this.confidence = confidence;
    }

    public String getProviderUtteranceId() {
        return providerUtteranceId;
    }

    public String getText() {
        return text;
    }

    public String getEventType() {
        return eventType;
    }

    public Double getConfidence() {
        return confidence;
    }
}
