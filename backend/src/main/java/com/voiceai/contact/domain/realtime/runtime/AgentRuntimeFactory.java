package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class AgentRuntimeFactory {

    private final ObjectProvider<StreamingSttProvider> sttProviderFactory;
    private final ObjectProvider<StreamingLlmProvider> llmProviderFactory;
    private final ObjectProvider<StreamingTtsProvider> ttsProviderFactory;
    private final ConversationSilenceConfig silenceConfig;

    public AgentRuntimeFactory(
            ObjectProvider<StreamingSttProvider> sttProviderFactory,
            ObjectProvider<StreamingLlmProvider> llmProviderFactory,
            ObjectProvider<StreamingTtsProvider> ttsProviderFactory,
            ConversationSilenceConfig silenceConfig) {
        this.sttProviderFactory = sttProviderFactory;
        this.llmProviderFactory = llmProviderFactory;
        this.ttsProviderFactory = ttsProviderFactory;
        this.silenceConfig = silenceConfig;
    }

    public AgentRuntime createRuntime() {
        return new AgentRuntime(
                sttProviderFactory,
                llmProviderFactory.getObject(),
                ttsProviderFactory,
                new TurnController(),
                silenceConfig
        );
    }
}
