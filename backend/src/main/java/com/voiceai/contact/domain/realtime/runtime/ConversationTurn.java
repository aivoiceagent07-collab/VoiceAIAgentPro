package com.voiceai.contact.domain.realtime.runtime;

public class ConversationTurn {
    private final String turnId;
    private final String role;
    private StringBuilder text;
    private final long timestamp;
    private String status;

    public ConversationTurn(String turnId, String role, String initialText, long timestamp, String status) {
        this.turnId = turnId;
        this.role = role;
        this.text = new StringBuilder(initialText == null ? "" : initialText);
        this.timestamp = timestamp;
        this.status = status;
    }

    public String getTurnId() {
        return turnId;
    }

    public String getRole() {
        return role;
    }

    public String getText() {
        return text.toString();
    }

    public void appendText(String additionalText) {
        if (additionalText != null) {
            this.text.append(additionalText);
        }
    }

    public long getTimestamp() {
        return timestamp;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
