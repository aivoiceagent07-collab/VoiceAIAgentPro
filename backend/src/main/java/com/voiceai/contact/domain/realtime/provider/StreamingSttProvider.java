package com.voiceai.contact.domain.realtime.provider;

import com.voiceai.contact.domain.realtime.provider.config.SttConfig;

public interface StreamingSttProvider {
    void startStream(SttConfig config);
    void stopStream();
    void onAudioFrame(byte[] pcmData);
    
    void setListener(SttListener listener);
    
    interface SttListener {
        void onPartialTranscript(SttEvent event);
        void onFinalTranscript(SttEvent event);
        void onSpeechStart(SttEvent event);
        void onSpeechEnd(SttEvent event);
        void onTimeout();
        void onError(Throwable t);
    }
}
