package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeLlmProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeSttProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeTtsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AgentRuntimeSilenceTest {

    private AgentRuntime runtime;
    private FakeLlmProvider llmProvider;
    private List<FakeTtsProvider> ttsProviders;
    private List<FakeSttProvider> sttProviders;
    private TurnController turnController;
    private RealtimeAudioOutput mockAudioOutput;
    private AgentRuntimeConfig config;
    private boolean isSessionClosed;
    private ConversationSilenceConfig silenceConfig;
    private CountDownLatch sessionCloseLatch;

    @BeforeEach
    void setUp() {
        sttProviders = new java.util.concurrent.CopyOnWriteArrayList<>();
        ObjectProvider<StreamingSttProvider> sttProviderFactory = new ObjectProvider<>() {
            @Override
            public StreamingSttProvider getObject() {
                FakeSttProvider provider = new FakeSttProvider();
                sttProviders.add(provider);
                return provider;
            }
            @Override public StreamingSttProvider getObject(Object... args) { return getObject(); }
            @Override public StreamingSttProvider getIfAvailable() { return getObject(); }
            @Override public StreamingSttProvider getIfUnique() { return getObject(); }
        };

        llmProvider = new FakeLlmProvider();
        ttsProviders = new java.util.concurrent.CopyOnWriteArrayList<>();
        turnController = new TurnController();
        isSessionClosed = false;
        sessionCloseLatch = new CountDownLatch(1);
        
        ObjectProvider<StreamingTtsProvider> ttsProviderFactory = new ObjectProvider<>() {
            @Override
            public StreamingTtsProvider getObject() {
                FakeTtsProvider provider = new FakeTtsProvider();
                ttsProviders.add(provider);
                return provider;
            }
            @Override public StreamingTtsProvider getObject(Object... args) { return getObject(); }
            @Override public StreamingTtsProvider getIfAvailable() { return getObject(); }
            @Override public StreamingTtsProvider getIfUnique() { return getObject(); }
        };
        
        silenceConfig = new ConversationSilenceConfig();
        silenceConfig.setFirstPromptMs(100);
        silenceConfig.setDisconnectMs(100);
        
        runtime = new AgentRuntime(sttProviderFactory, llmProvider, ttsProviderFactory, turnController, silenceConfig);
        
        config = new AgentRuntimeConfig(
                UUID.randomUUID(), "hi-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", null, List.of()
        );
        mockAudioOutput = new RealtimeAudioOutput() {
            @Override public boolean sendAudio(byte[] audioData, int turnGeneration) { return true; }
            @Override public void sendError(String code, String message) {}
            @Override public void sendControlMessage(String json) {
                if (json.contains("close_session")) {
                    isSessionClosed = true;
                    sessionCloseLatch.countDown();
                } else if (json.contains("closing_audio_complete")) {
                    java.util.concurrent.CompletableFuture.runAsync(() -> {
                        try { Thread.sleep(50); } catch (InterruptedException e) {}
                        runtime.acknowledgeClosingPlayback();
                    });
                }
            }
            @Override public void clearAudioQueue(int upToGeneration) {}
            @Override public java.util.concurrent.CompletableFuture<Void> awaitAudioQueueDrained() {
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            @Override public void closeSession() { 
                isSessionClosed = true; 
                sessionCloseLatch.countDown();
            }
        };
        runtime.initialize("test-session", config, mockAudioOutput);
    }

    private FakeSttProvider getSttProvider() {
        return sttProviders.get(sttProviders.size() - 1);
    }
    
    private FakeTtsProvider getLastTtsProvider() {
        if (ttsProviders.isEmpty()) return null;
        return ttsProviders.get(ttsProviders.size() - 1);
    }

    @Test
    void testHindiSilencePrompts() throws InterruptedException {
        runtime.startSession();
        // Wait for first prompt
        Thread.sleep(350);
        
        FakeTtsProvider promptTts = getLastTtsProvider();
        assertNotNull(promptTts, "TTS provider should be created for first prompt");
        assertEquals("hi-IN", promptTts.lastLanguage, "TTS language should match config");
        assertEquals(silenceConfig.getPrompt("hi-IN", 0), promptTts.lastText, "Should play Hindi first prompt");
        
        // Complete the first prompt to start the second timer
        promptTts.simulateComplete(promptTts.getCurrentTurnId());
        
        // Wait for second prompt
        Thread.sleep(350);
        
        FakeTtsProvider closingTts = getLastTtsProvider();
        assertNotSame(promptTts, closingTts, "Should create a new TTS provider for closing prompt");
        assertEquals("hi-IN", closingTts.lastLanguage, "TTS language should match config");
        assertEquals(silenceConfig.getClosingPrompt("hi-IN", 0), closingTts.lastText, "Should play Hindi closing prompt");
        
        // Complete the closing prompt
        closingTts.simulateComplete(closingTts.getCurrentTurnId());
        
        assertTrue(sessionCloseLatch.await(1, TimeUnit.SECONDS), "Session should be closed");
        assertTrue(isSessionClosed);
    }

    @Test
    void testSpeechCancelsClosing() throws InterruptedException {
        runtime.startSession();
        // Wait for first prompt
        Thread.sleep(350);
        getLastTtsProvider().simulateComplete(getLastTtsProvider().getCurrentTurnId());
        
        // Wait for second prompt
        Thread.sleep(350);
        FakeTtsProvider closingTts = getLastTtsProvider();
        assertNotNull(closingTts);
        
        // User speaks while closing prompt is playing
        getSttProvider().simulateSpeechStart(getSttProvider().getCurrentTurnId());
        
        // Complete the closing prompt (which is now cancelled)
        closingTts.simulateComplete(closingTts.getCurrentTurnId());
        
        assertFalse(isSessionClosed, "Session should not be closed if user spoke");
    }

    @Test
    void testSpeechResetsTimer() throws InterruptedException {
        runtime.startSession();
        // wait almost up to first prompt
        Thread.sleep(50);
        
        // User speaks, cancels timer
        getSttProvider().simulateSpeechStart(getSttProvider().getCurrentTurnId());
        Thread.sleep(100);
        
        assertNull(getLastTtsProvider(), "First prompt should not play because timer was cancelled");
    }

    @Test
    void testInputLockedAfterTermination() throws InterruptedException {
        runtime.startSession();
        
        // Wait for first prompt
        Thread.sleep(350);
        getLastTtsProvider().simulateComplete(getLastTtsProvider().getCurrentTurnId());
        
        // Wait for second prompt
        Thread.sleep(350);
        FakeTtsProvider closingTts = getLastTtsProvider();
        assertNotNull(closingTts);
        
        // Complete the closing prompt, entering CLOSING_AUDIO_DRAIN
        closingTts.simulateComplete(closingTts.getCurrentTurnId());
        
        // Simulate genuine playback completion, which terminates the session
        runtime.acknowledgeClosingPlayback();
        
        // Simulate user speech and transcript AFTER termination
        getSttProvider().simulateSpeechStart(getSttProvider().getCurrentTurnId());
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello, are you there?");
        
        // The LLM shouldn't be invoked because input is locked
        assertEquals(0, llmProvider.callCount, "LLM should not be called after closing input lock");
        
        // Session should be correctly closed eventually
        assertTrue(sessionCloseLatch.await(1, TimeUnit.SECONDS), "Session should be closed");
        assertTrue(isSessionClosed);
    }

    @Test
    void testBargeInDuringClosingPlayback() throws InterruptedException {
        runtime.startSession();
        
        // Wait for first prompt
        Thread.sleep(350);
        getLastTtsProvider().simulateComplete(getLastTtsProvider().getCurrentTurnId());
        
        // Wait for second prompt
        Thread.sleep(350);
        FakeTtsProvider closingTts = getLastTtsProvider();
        assertNotNull(closingTts);
        
        // Complete the closing prompt, entering CLOSING_AUDIO_DRAIN
        // and audio drain completes instantly in Fake, so state goes to CLOSING_PLAYBACK
        closingTts.simulateComplete(closingTts.getCurrentTurnId());
        
        // Simulate user speech and transcript while closing (playback still running in browser)
        getSttProvider().simulateSpeechStart(getSttProvider().getCurrentTurnId());
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello, are you there?");
        
        // The LLM SHOULD be invoked because barge-in is allowed during CLOSING_PLAYBACK
        assertEquals(1, llmProvider.callCount, "LLM should be called after closing barge-in");
        
        // Later, if a stale playback completion arrives, it should be ignored
        runtime.acknowledgeClosingPlayback();
        assertFalse(isSessionClosed, "Session should remain open despite late playback completion");
    }
}
