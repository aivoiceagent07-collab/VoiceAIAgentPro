package com.voiceai.contact.domain.realtime.provider.fake;

import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.config.SttConfig;
import com.voiceai.contact.domain.realtime.provider.SttEvent;

public class FakeSttProvider implements StreamingSttProvider {
    
    private SttListener listener;
    private int currentTurnId = 0;

    public void setListener(SttListener listener) {
        this.listener = listener;
    }
    
    // Test hooks
    public boolean isStarted = false;
    public boolean failOnStart = false;

    @Override
    public void startStream(SttConfig config) {
        if (failOnStart) throw new RuntimeException("Simulated start failure");
        currentTurnId++;
        isStarted = true;
    }

    @Override
    public void stopStream() {
        currentTurnId++;
        isStarted = false;
    }

    @Override
    public void onAudioFrame(byte[] pcmData) {}
    
    public int getCurrentTurnId() {
        return currentTurnId;
    }

    public void simulateTimeout() {
        if (listener != null) listener.onTimeout();
    }

    private int utteranceCounter = 0;

    public void simulatePartial(int turnId, String text) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onPartialTranscript(new SttEvent(String.valueOf(utteranceCounter), text, "transcript.partial", null));
    }
    
    public void simulateFinal(int turnId, String text) {
        if (turnId != currentTurnId) return;
        utteranceCounter++;
        if (listener != null) listener.onFinalTranscript(new SttEvent(String.valueOf(utteranceCounter), text, "transcript.final", null));
    }
    
    public void simulateDuplicateFinal(int turnId, String text) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onFinalTranscript(new SttEvent(String.valueOf(utteranceCounter), text, "transcript.final", null));
    }

    public void simulateError(int turnId, Throwable t) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onError(t);
    }

    public void simulateSpeechStart(int turnId) {
        if (turnId != currentTurnId) return;
        utteranceCounter++;
        if (listener != null) listener.onSpeechStart(new SttEvent(String.valueOf(utteranceCounter), "", "vad.speech_start", null));
    }
    
    public void simulateSpeechEnd(int turnId) {
        if (turnId != currentTurnId) return;
        if (listener != null) listener.onSpeechEnd(new SttEvent(String.valueOf(utteranceCounter), "", "vad.speech_end", null));
    }
}
