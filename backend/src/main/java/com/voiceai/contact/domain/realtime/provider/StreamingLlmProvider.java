package com.voiceai.contact.domain.realtime.provider;

import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.runtime.ChatMessage;
import java.util.List;

public interface StreamingLlmProvider {
    void streamChat(List<ChatMessage> messages, LlmConfig config);
    void cancel();
    
    void setListener(LlmListener listener);
    
    interface LlmListener {
        void onToken(String token);
        void onComplete();
        void onError(Throwable t);
    }
}
