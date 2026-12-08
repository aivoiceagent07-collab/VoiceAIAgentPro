package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.provider.SttEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class AgentRuntimeClassifierConcurrencyTest {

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
    void testStaleClassifierCallbackDoesNotProcessTurn() {
        org.mockito.ArgumentCaptor<StreamingSttProvider.SttListener> sttListenerCaptor = org.mockito.ArgumentCaptor.forClass(StreamingSttProvider.SttListener.class);
        verify(sttProvider).setListener(sttListenerCaptor.capture());
        StreamingSttProvider.SttListener sttListener = sttListenerCaptor.getValue();

        // 1. Simulate user finishing Turn A with ambiguous text
        sttListener.onFinalTranscript(new SttEvent("id1", "Nvm, thank you", "transcript.final", 1.0));
        
        // Classifier listener created for Turn A
        StreamingLlmProvider.LlmListener classifierListenerA = activeLlmListener.get();
        assertNotNull(classifierListenerA);

        // 2. User interrupts Turn A before classifier completes
        sttListener.onSpeechStart(new SttEvent("id2", "", "vad.speech_start", 1.0));
        
        // User says something clear
        sttListener.onFinalTranscript(new SttEvent("id2", "What is the time", "transcript.final", 1.0));
        
        // 3. Stale classifier from Turn A completes
        classifierListenerA.onToken("END_CONVERSATION");
        classifierListenerA.onComplete();

        // Verify that it did not process the turn! If it had processed it, it would have sent a farewell and closed.
        verify(audioOutput, never()).sendControlMessage(contains("\"closing_audio_complete\""));
    }

    @Test
    void testCancelInstructionDoesNotPersist() {
        org.mockito.ArgumentCaptor<StreamingSttProvider.SttListener> sttListenerCaptor = org.mockito.ArgumentCaptor.forClass(StreamingSttProvider.SttListener.class);
        verify(sttProvider).setListener(sttListenerCaptor.capture());
        StreamingSttProvider.SttListener sttListener = sttListenerCaptor.getValue();

        // 1. Simulate cancellation intent
        sttListener.onFinalTranscript(new SttEvent("id1", "never mind cancel that", "transcript.final", 1.0));
        
        // Classifier listener created for Turn 1
        StreamingLlmProvider.LlmListener classifierListenerA = activeLlmListener.get();
        classifierListenerA.onToken("CANCEL_CURRENT_REQUEST");
        classifierListenerA.onComplete();

        // Capture the LLM stream parameters for Turn 1
        org.mockito.ArgumentCaptor<LlmConfig> llmConfigCaptor1 = org.mockito.ArgumentCaptor.forClass(LlmConfig.class);
        verify(llmProvider, times(2)).streamChat(anyList(), llmConfigCaptor1.capture());
        
        LlmConfig config1 = llmConfigCaptor1.getAllValues().get(1); // The second call is the actual response
        assertEquals(LlmConfig.Kind.CLASSIFIER, llmConfigCaptor1.getAllValues().get(0).kind());
        assertEquals(LlmConfig.Kind.CONVERSATION, config1.kind());
        assertEquals(config1.turnId(), llmConfigCaptor1.getAllValues().get(0).turnId());
        assertTrue(config1.systemPrompt().contains("cancel or ignore their previous request"));

        // 2. User asks a new question
        sttListener.onFinalTranscript(new SttEvent("id2", "What is the time", "transcript.final", 1.0));
        
        // Capture the LLM stream parameters for Turn 2
        org.mockito.ArgumentCaptor<LlmConfig> llmConfigCaptor2 = org.mockito.ArgumentCaptor.forClass(LlmConfig.class);
        verify(llmProvider, times(3)).streamChat(anyList(), llmConfigCaptor2.capture());
        
        LlmConfig config2 = llmConfigCaptor2.getAllValues().get(2); // The third call is the actual response for Turn 2
        
        // Verify that the cancellation instruction is NOT present in the system prompt for Turn 2
        assertFalse(config2.systemPrompt().contains("cancel or ignore their previous request"));
        assertEquals("system-prompt", config2.systemPrompt());
    }
}
