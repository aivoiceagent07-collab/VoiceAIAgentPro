package com.voiceai.contact.domain.realtime.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ConversationContext {
    private final String sessionId;
    private final String conversationId;
    private final List<ConversationTurn> turns = new ArrayList<>();
    private ConversationTurn activeAssistantTurn = null;

    public ConversationContext(String sessionId, String conversationId) {
        this.sessionId = sessionId;
        this.conversationId = conversationId;
    }

    public String getConversationId() {
        return conversationId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public synchronized void addUserTurn(String turnId, String text) {
        turns.add(new ConversationTurn(turnId, "USER", text, System.currentTimeMillis(), "COMPLETED"));
    }

    public synchronized void beginAssistantTurn(String turnId) {
        activeAssistantTurn = new ConversationTurn(turnId, "ASSISTANT", "", System.currentTimeMillis(), "IN_PROGRESS");
    }

    public synchronized void appendAssistantText(String text) {
        if (activeAssistantTurn != null) {
            activeAssistantTurn.appendText(text);
        }
    }

    public synchronized void completeAssistantTurn() {
        if (activeAssistantTurn != null) {
            activeAssistantTurn.setStatus("COMPLETED");
            turns.add(activeAssistantTurn);
            activeAssistantTurn = null;
        }
    }

    public synchronized void cancelAssistantTurn() {
        if (activeAssistantTurn != null) {
            // Omit incomplete turn completely to avoid polluting context
            activeAssistantTurn = null;
        }
    }

    public synchronized List<ConversationTurn> getTurns() {
        return Collections.unmodifiableList(new ArrayList<>(turns));
    }

    public synchronized List<ChatMessage> getMessagesForLlm() {
        List<ChatMessage> messages = new ArrayList<>();
        for (ConversationTurn turn : turns) {
            if ("COMPLETED".equals(turn.getStatus())) {
                messages.add(new ChatMessage(turn.getRole().toLowerCase(), turn.getText()));
            }
        }
        return messages;
    }

    public synchronized void clear() {
        turns.clear();
        activeAssistantTurn = null;
    }
}
