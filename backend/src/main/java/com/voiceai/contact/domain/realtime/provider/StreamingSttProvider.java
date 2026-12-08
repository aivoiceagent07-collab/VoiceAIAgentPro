package com.voiceai.contact.domain.realtime.provider;

import com.voiceai.contact.domain.realtime.provider.config.SttConfig;

public interface StreamingSttProvider {
    void startStream(SttConfig config);
    default java.util.concurrent.CompletableFuture<Void> connect(SttConfig config) {
        startStream(config);
        return java.util.concurrent.CompletableFuture.completedFuture(null);
    }

    void stopStream();
    void onAudioFrame(byte[] pcmData);
    
    void setListener(SttListener listener);
    
    default Double getConnectionLatencyMs() {
        return null;
    }

    interface SttListener {
        void onPartialTranscript(SttEvent event);
        void onFinalTranscript(SttEvent event);
        void onSpeechStart(SttEvent event);
        void onSpeechEnd(SttEvent event);
        void onTimeout();
        void onError(Throwable t);
    }
}
