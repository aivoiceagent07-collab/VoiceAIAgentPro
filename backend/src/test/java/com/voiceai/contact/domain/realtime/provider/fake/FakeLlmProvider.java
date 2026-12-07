package com.voiceai.contact.domain.realtime.provider.fake;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import java.util.List;

public class FakeLlmProvider implements StreamingLlmProvider {

    private LlmListener listener;
    private int currentTurnId = 0;
    public String lastInput = null;
    public List<ChatMessage> lastMessages = null;
    public int callCount = 0;

    public void setListener(LlmListener listener) {
        this.listener = listener;
    }
    
    @Override
    public void streamChat(List<ChatMessage> messages, LlmConfig config) {
        currentTurnId++;
        callCount++;
        this.lastMessages = messages;
        if (messages != null && !messages.isEmpty()) {
            this.lastInput = messages.get(messages.size() - 1).getContent();
        } else {
            this.lastInput = null;
        }
    }

    @Override
    public void cancel() {
        currentTurnId++;
    }
    
    // Test hook
    public int getCurrentTurnId() {
        return currentTurnId;
    }

    public void simulateToken(int turnId, String token) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onToken(token);
    }
    
    public void simulateComplete(int turnId) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onComplete();
    }

    public void simulateComplete(int turnId, String finishReason) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onComplete(finishReason);
    }

    public void simulateError(int turnId, Throwable t) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onError(t);
    }
}
