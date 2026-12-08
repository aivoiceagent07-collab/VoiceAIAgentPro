package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.metrics.VoiceMetricsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class AgentRuntimeFactory {

    private final ObjectProvider<StreamingSttProvider> sttProviderFactory;
    private final ObjectProvider<StreamingLlmProvider> llmProviderFactory;
    private final ObjectProvider<StreamingTtsProvider> ttsProviderFactory;
    private final ConversationSilenceConfig silenceConfig;
    private final VoiceLimits voiceLimits;
    private final ObjectProvider<VoiceMetricsService> metricsServiceProvider;

    public AgentRuntimeFactory(
            ObjectProvider<StreamingSttProvider> sttProviderFactory,
            ObjectProvider<StreamingLlmProvider> llmProviderFactory,
            ObjectProvider<StreamingTtsProvider> ttsProviderFactory,
            ConversationSilenceConfig silenceConfig) {
        this(sttProviderFactory, llmProviderFactory, ttsProviderFactory, silenceConfig, null, VoiceLimits.defaults());
    }

    @Autowired
    public AgentRuntimeFactory(
            ObjectProvider<StreamingSttProvider> sttProviderFactory,
            ObjectProvider<StreamingLlmProvider> llmProviderFactory,
            ObjectProvider<StreamingTtsProvider> ttsProviderFactory,
            ConversationSilenceConfig silenceConfig,
            ObjectProvider<VoiceMetricsService> metricsServiceProvider, VoiceLimits voiceLimits) {
        this.sttProviderFactory = sttProviderFactory;
        this.llmProviderFactory = llmProviderFactory;
        this.ttsProviderFactory = ttsProviderFactory;
        this.silenceConfig = silenceConfig;
        this.voiceLimits = voiceLimits;
        this.metricsServiceProvider = metricsServiceProvider;
    }

    public AgentRuntime createRuntime() {
        VoiceMetricsService metricsService = metricsServiceProvider != null ? metricsServiceProvider.getIfAvailable() : null;
        return new AgentRuntime(
                sttProviderFactory,
                llmProviderFactory.getObject(),
                ttsProviderFactory,
                new TurnController(),
                silenceConfig,
                metricsService, voiceLimits
        );
    }
}
