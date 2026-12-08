package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.SttEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

public class AgentRuntimeConcurrencyTest {

    private AgentRuntime agentRuntime;
    private StreamingSttProvider sttProvider;
    private StreamingLlmProvider llmProvider;
    private StreamingTtsProvider ttsProvider1;
    private StreamingTtsProvider ttsProvider2;
    private RealtimeAudioOutput audioOutput;
    
    private AtomicReference<StreamingLlmProvider.LlmListener> activeLlmListener = new AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        llmProvider = mock(StreamingLlmProvider.class);
        ttsProvider1 = mock(StreamingTtsProvider.class);
        ttsProvider2 = mock(StreamingTtsProvider.class);
        
        doAnswer(inv -> {
            activeLlmListener.set(inv.getArgument(0));
            return null;
        }).when(llmProvider).setListener(any());

        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        when(sttFactory.getObject()).thenReturn(sttProvider);

        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        when(ttsFactory.getObject()).thenReturn(ttsProvider1).thenReturn(ttsProvider2);

        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        agentRuntime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        audioOutput = mock(RealtimeAudioOutput.class);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                java.util.UUID.randomUUID(), "workspace1", "test-agent", 
                "en-US", "stt-model", "tts-model", 
                0.7, "system-prompt", null, java.util.Collections.emptyList()
        );
        agentRuntime.initialize("test-session", config, audioOutput);
        agentRuntime.startSession();
    }

    @Test
    void testStaleLlmCompletionDoesNotFlushNewTts() {
        // Capture the STT listener to simulate events
        org.mockito.ArgumentCaptor<StreamingSttProvider.SttListener> sttListenerCaptor = org.mockito.ArgumentCaptor.forClass(StreamingSttProvider.SttListener.class);
        verify(sttProvider).setListener(sttListenerCaptor.capture());
        StreamingSttProvider.SttListener sttListener = sttListenerCaptor.getValue();

        // 1. Simulate user finishing Turn A
        sttListener.onFinalTranscript(new SttEvent("id1", "Hello Turn A", "transcript.final", 1.0));
        
        // Save the LLM listener for Turn A
        StreamingLlmProvider.LlmListener turnAListener = activeLlmListener.get();
        
        // 2. Simulate user barge-in and start of Turn B
        sttListener.onSpeechStart(new SttEvent("id2", "", "vad.speech_start", 1.0));
        sttListener.onFinalTranscript(new SttEvent("id2", "Hello Turn B", "transcript.final", 1.0));
        
        // Turn B creates a new LLM listener (because we isolate them now)
        StreamingLlmProvider.LlmListener turnBListener = activeLlmListener.get();
        
        // 3. Turn A's background LLM stream eventually calls onComplete
        // This is the stale callback.
        turnAListener.onComplete();
        
        // 4. Verify that Turn B's TTS provider (ttsProvider2) is NEVER flushed by Turn A's onComplete
        verify(ttsProvider2, never()).flush();
        
        // Also verify that the new listener is indeed different
        org.junit.jupiter.api.Assertions.assertNotEquals(turnAListener, turnBListener);
    }
}
