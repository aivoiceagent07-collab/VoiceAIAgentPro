package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.UUID;
import com.voiceai.contact.domain.realtime.provider.SttEvent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

public class AgentRuntimeGreetingTest {

    @Test
    void testStartSessionWithoutGreeting() {
        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        StreamingSttProvider sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        when(sttFactory.getObject()).thenReturn(sttProvider);
        
        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        StreamingLlmProvider llmProvider = mock(StreamingLlmProvider.class);
        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        AgentRuntime runtime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", null, List.of()
        );
        
        RealtimeAudioOutput audioOutput = mock(RealtimeAudioOutput.class);
        
        runtime.initialize("sess1", config, audioOutput);
        runtime.startSession();
        
        // Ensure TTS was NOT created
        verify(ttsFactory, never()).getObject();

    }

    @Test
    void testStartSessionWithGreeting() {
        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        StreamingSttProvider sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        when(sttFactory.getObject()).thenReturn(sttProvider);
        
        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        StreamingTtsProvider ttsProvider = mock(StreamingTtsProvider.class);
        when(ttsFactory.getObject()).thenReturn(ttsProvider);
        
        StreamingLlmProvider llmProvider = mock(StreamingLlmProvider.class);
        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        AgentRuntime runtime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", "Hello there!", List.of()
        );
        
        RealtimeAudioOutput audioOutput = mock(RealtimeAudioOutput.class);
        
        runtime.initialize("sess1", config, audioOutput);
        runtime.startSession();
        
        // Verify TTS was created and streamText was called
        verify(ttsFactory, times(1)).getObject();
        verify(ttsProvider).streamText("Hello there!");
        verify(ttsProvider).flush();
        
        ArgumentCaptor<StreamingTtsProvider.TtsListener> captor = ArgumentCaptor.forClass(StreamingTtsProvider.TtsListener.class);
        verify(ttsProvider).setListener(captor.capture());
        

    }

    @Test
    void testGreetingBargeIn() {
        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        StreamingSttProvider sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        when(sttFactory.getObject()).thenReturn(sttProvider);
        
        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        StreamingTtsProvider ttsProvider = mock(StreamingTtsProvider.class);
        when(ttsFactory.getObject()).thenReturn(ttsProvider);
        
        StreamingLlmProvider llmProvider = mock(StreamingLlmProvider.class);
        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        AgentRuntime runtime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", "Hello there!", List.of()
        );
        
        RealtimeAudioOutput audioOutput = mock(RealtimeAudioOutput.class);
        
        runtime.initialize("sess1", config, audioOutput);
        runtime.startSession();
        
        ArgumentCaptor<StreamingSttProvider.SttListener> sttCaptor = ArgumentCaptor.forClass(StreamingSttProvider.SttListener.class);
        verify(sttProvider).setListener(sttCaptor.capture());
        
        // User barges in
        sttCaptor.getValue().onSpeechStart(new SttEvent("id", "hel", "speech_start", 0.9));
        
        // Verify TTS was cancelled
        verify(ttsProvider).cancel();
    }

    @Test
    void testGreetingTtsFailure() {
        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        StreamingSttProvider sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        when(sttFactory.getObject()).thenReturn(sttProvider);
        
        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        StreamingTtsProvider ttsProvider = mock(StreamingTtsProvider.class);
        when(ttsFactory.getObject()).thenReturn(ttsProvider);
        
        StreamingLlmProvider llmProvider = mock(StreamingLlmProvider.class);
        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        AgentRuntime runtime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", "Hello there!", List.of()
        );
        
        RealtimeAudioOutput audioOutput = mock(RealtimeAudioOutput.class);
        
        runtime.initialize("sess1", config, audioOutput);
        runtime.startSession();
        
        ArgumentCaptor<StreamingTtsProvider.TtsListener> ttsCaptor = ArgumentCaptor.forClass(StreamingTtsProvider.TtsListener.class);
        verify(ttsProvider).setListener(ttsCaptor.capture());
        
        // Simulate error
        ttsCaptor.getValue().onError(new RuntimeException("TTS Failed"));
        
        // Verify it didn't crash and we are done
        verify(ttsProvider, never()).cancel();
    }

    @Test
    void testGreetingSessionClosure() {
        ObjectProvider<StreamingSttProvider> sttFactory = mock(ObjectProvider.class);
        StreamingSttProvider sttProvider = mock(StreamingSttProvider.class);
        when(sttProvider.connect(any())).thenCallRealMethod();
        when(sttFactory.getObject()).thenReturn(sttProvider);
        
        ObjectProvider<StreamingTtsProvider> ttsFactory = mock(ObjectProvider.class);
        StreamingTtsProvider ttsProvider = mock(StreamingTtsProvider.class);
        when(ttsFactory.getObject()).thenReturn(ttsProvider);
        
        StreamingLlmProvider llmProvider = mock(StreamingLlmProvider.class);
        TurnController turnController = new TurnController();
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        
        AgentRuntime runtime = new AgentRuntime(sttFactory, llmProvider, ttsFactory, turnController, silenceConfig);
        
        AgentRuntimeConfig config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", "Hello there!", List.of()
        );
        
        RealtimeAudioOutput audioOutput = mock(RealtimeAudioOutput.class);
        
        runtime.initialize("sess1", config, audioOutput);
        runtime.startSession();
        
        ArgumentCaptor<StreamingTtsProvider.TtsListener> ttsCaptor = ArgumentCaptor.forClass(StreamingTtsProvider.TtsListener.class);
        verify(ttsProvider).setListener(ttsCaptor.capture());
        
        // Close session
        runtime.terminateSession("test_closure");
        
        // TTS should be cancelled
        verify(ttsProvider).cancel();
    }
}
