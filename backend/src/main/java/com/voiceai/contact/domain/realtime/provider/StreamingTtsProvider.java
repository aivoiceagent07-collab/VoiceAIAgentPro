package com.voiceai.contact.domain.realtime.provider;

import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;

public interface StreamingTtsProvider {
    void startStream(TtsConfig config);
    void streamText(String textChunk);
    void flush();
    void cancel();
    
    void setListener(TtsListener listener);
    
    default Double getConnectionLatencyMs() {
        return null;
    }

    interface TtsListener {
        void onAudioChunk(byte[] audioData);
        void onComplete();
        void onError(Throwable t);
    }
}
