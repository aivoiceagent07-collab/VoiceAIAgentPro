package com.voiceai.contact.domain.realtime.provider.fake;

import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import java.util.ArrayList;
import java.util.List;

public class FakeTtsProvider implements StreamingTtsProvider {
    
    private TtsListener listener;
    private int currentTurnId = 0;
    public List<String> receivedText = new ArrayList<>();
    public String lastLanguage;
    public String lastText;

    public boolean isCancelled = false;
    public int flushCount;

    public void setListener(TtsListener listener) {
        this.listener = listener;
    }
    
    @Override
    public void startStream(TtsConfig config) {
        currentTurnId++;
        receivedText.clear();
        isCancelled = false;
        lastLanguage = config.language();
    }

    @Override
    public void streamText(String textChunk) {
        receivedText.add(textChunk);
        lastText = textChunk;
    }
    
    @Override
    public void flush() {
        flushCount++;
    }

    @Override
    public void cancel() {
        currentTurnId++;
        receivedText.clear();
        isCancelled = true;
    }
    
    // Test hook
    public int getCurrentTurnId() {
        return currentTurnId;
    }

    public void simulateAudioChunk(int turnId, byte[] data) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onAudioChunk(data);
    }

    public void simulateComplete(int turnId) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onComplete();
    }

    public void simulateError(int turnId, Throwable t) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onError(t);
    }
}
