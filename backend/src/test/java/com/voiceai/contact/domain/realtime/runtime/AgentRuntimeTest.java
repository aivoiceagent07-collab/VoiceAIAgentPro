package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeLlmProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeSttProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeTtsProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AgentRuntimeTest {

    private List<FakeSttProvider> sttProviders;
    private FakeLlmProvider llmProvider;
    private List<FakeTtsProvider> ttsProviders;
    private TurnController turnController;
    private AgentRuntime runtime;
    private List<String> errorCodes;
    private RealtimeAudioOutput mockAudioOutput;
    private AgentRuntimeConfig config;

    private boolean isSessionClosed;
    private boolean sttProviderFailOnNext = false;

    @BeforeEach
    void setUp() {
        sttProviders = new ArrayList<>();
        ObjectProvider<StreamingSttProvider> sttProviderFactory = new ObjectProvider<>() {
            @Override
            public StreamingSttProvider getObject() {
                FakeSttProvider provider = new FakeSttProvider();
                if (sttProviderFailOnNext) {
                    provider.failOnStart = true;
                    sttProviderFailOnNext = false;
                }
                sttProviders.add(provider);
                return provider;
            }
            @Override public StreamingSttProvider getObject(Object... args) { return getObject(); }
            @Override public StreamingSttProvider getIfAvailable() { return getObject(); }
            @Override public StreamingSttProvider getIfUnique() { return getObject(); }
        };
        llmProvider = new FakeLlmProvider();
        ttsProviders = new ArrayList<>();
        turnController = new TurnController();
        errorCodes = new ArrayList<>();
        isSessionClosed = false;
        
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
        
        ConversationSilenceConfig silenceConfig = new ConversationSilenceConfig();
        silenceConfig.setFirstPromptMs(10000);
        silenceConfig.setDisconnectMs(10000);
        
        runtime = new AgentRuntime(sttProviderFactory, llmProvider, ttsProviderFactory, turnController, silenceConfig);
        
        config = new AgentRuntimeConfig(
                UUID.randomUUID(), "en-IN", "stt", "tts", "voice", "llm", 0.7, "Prompt", null, List.of()
        );
        mockAudioOutput = new RealtimeAudioOutput() {
            @Override
            public boolean sendAudio(byte[] audioData, int turnGeneration) { return true; }
            @Override
            public void sendError(String code, String message) { errorCodes.add(code); }
            @Override
            public void sendControlMessage(String json) {}
            @Override
            public void clearAudioQueue(int upToGeneration) {}
            @Override
            public java.util.concurrent.CompletableFuture<Void> awaitAudioQueueDrained() {
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            @Override
            public void closeSession() { isSessionClosed = true; }
        };
        runtime.initialize("test-session", config, mockAudioOutput);
        runtime.startSession();
    }

    private FakeSttProvider getSttProvider() {
        return sttProviders.get(sttProviders.size() - 1);
    }

    @Test
    void testSuccessfulTurn() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        
        assertTrue(turnController.isActive());
        assertEquals("Hello", llmProvider.lastInput);
        
        int llmTurn = llmProvider.getCurrentTurnId();
        llmProvider.simulateToken(llmTurn, "Hi");
        llmProvider.simulateToken(llmTurn, " there");
        
        FakeTtsProvider currentTts = ttsProviders.get(ttsProviders.size() - 1);
        assertEquals(2, currentTts.receivedText.size());
        assertEquals("Hi", currentTts.receivedText.get(0));
        assertEquals(" there", currentTts.receivedText.get(1));
    }

    @Test
    void testTurnCancellationStaleEventRejection() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        assertTrue(turnController.isActive());
        
        int llmTurn1 = llmProvider.getCurrentTurnId();
        llmProvider.simulateToken(llmTurn1, "Hi");
        FakeTtsProvider tts1 = ttsProviders.get(0);
        assertEquals(1, tts1.receivedText.size());
        
        getSttProvider().simulateSpeechStart(sttTurn);
        assertFalse(turnController.isActive());
        
        int newSttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(newSttTurn, "How are you?");
        assertTrue(turnController.isActive());
        
        int llmTurn2 = llmProvider.getCurrentTurnId();
        FakeTtsProvider tts2 = ttsProviders.get(1);
        
        llmProvider.simulateToken(llmTurn1, " (late event)");
        assertTrue(tts2.receivedText.isEmpty());
        
        llmProvider.simulateToken(llmTurn2, "I am good");
        assertEquals(1, tts2.receivedText.size());
        assertEquals("I am good", tts2.receivedText.get(0));
    }

    @Test
    void testTtsListener_ZeroBytes_EmitsTtsSilentError() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        FakeTtsProvider localTts = ttsProviders.get(ttsProviders.size() - 1);

        int ttsTurn = localTts.getCurrentTurnId();
        localTts.simulateComplete(ttsTurn);

        assertTrue(errorCodes.contains("tts_silent"));
    }

    @Test
    void testTtsListener_NonZeroBytes_DoesNotEmitError() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        FakeTtsProvider localTts = ttsProviders.get(ttsProviders.size() - 1);

        int ttsTurn = localTts.getCurrentTurnId();
        localTts.simulateAudioChunk(ttsTurn, new byte[]{1, 2, 3});
        localTts.simulateComplete(ttsTurn);

        assertFalse(errorCodes.contains("tts_silent"));
    }

    @Test
    void testTtsListener_Turn1AudioDoesNotMaskTurn2Silence() {
        int sttTurn1 = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn1, "Hello");
        FakeTtsProvider tts1 = ttsProviders.get(ttsProviders.size() - 1);
        int ttsTurn1 = tts1.getCurrentTurnId();
        tts1.simulateAudioChunk(ttsTurn1, new byte[]{1, 2, 3});
        tts1.simulateComplete(ttsTurn1);
        assertFalse(errorCodes.contains("tts_silent"));

        int sttTurn2 = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn2, "How are you?");
        FakeTtsProvider tts2 = ttsProviders.get(ttsProviders.size() - 1);
        int ttsTurn2 = tts2.getCurrentTurnId();
        tts2.simulateComplete(ttsTurn2);

        assertTrue(errorCodes.contains("tts_silent"));
    }

    @Test
    void testLateAudioIsolation() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        FakeTtsProvider tts1 = ttsProviders.get(0);
        
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "How are you?");
        FakeTtsProvider tts2 = ttsProviders.get(1);
        
        tts1.simulateAudioChunk(tts1.getCurrentTurnId(), new byte[]{1, 2, 3});
        tts2.simulateComplete(tts2.getCurrentTurnId());
        
        assertTrue(errorCodes.contains("tts_silent"), "Turn 1 audio should not mask Turn 2 silence");
    }

    @Test
    void testPreviousTurnErrorCannotKillCurrentTurn() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        FakeTtsProvider tts1 = ttsProviders.get(0);
        
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "How are you?");
        FakeTtsProvider tts2 = ttsProviders.get(1);
        
        tts1.simulateError(tts1.getCurrentTurnId(), new RuntimeException("Late error"));
        
        assertFalse(errorCodes.contains("tts_failed"), "Turn 1 error should not kill Turn 2");
        assertFalse(isSessionClosed, "Realtime session should remain alive");
    }

    @Test
    void testTtsErrorDoesNotCloseSession() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        FakeTtsProvider tts = ttsProviders.get(0);
        
        tts.simulateError(tts.getCurrentTurnId(), new RuntimeException("TTS Error"));
        
        assertTrue(errorCodes.contains("tts_failed"), "Expected tts_failed to be emitted");
        assertFalse(turnController.isActive(), "Turn should become terminal/failed");
        assertTrue(tts.isCancelled, "TTS provider should be cancelled/invalidated");
        assertFalse(isSessionClosed, "Realtime session should NOT be closed");
    }

    @Test
    void testLlmFailureNotifiesTheBrowserAndCancelsOnlyTheFailedAudio() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        int failedTurn = llmProvider.getCurrentTurnId();
        FakeTtsProvider failedAudio = ttsProviders.get(0);

        llmProvider.simulateError(failedTurn, new IllegalStateException("Provider failure"));
        llmProvider.simulateToken(failedTurn, "late content");

        assertEquals(List.of("llm_failed"), errorCodes);
        assertFalse(turnController.isActive());
        assertTrue(failedAudio.isCancelled);
        assertTrue(failedAudio.receivedText.isEmpty());

        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "How are you?");
        llmProvider.simulateToken(llmProvider.getCurrentTurnId(), "Next turn");
        assertEquals(List.of("Next turn"), ttsProviders.get(1).receivedText);
    }

    @Test
    void testLengthFinishFlushesOnceReleasesTurnAndKeepsSpokenContext() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        int llmTurn = llmProvider.getCurrentTurnId();
        FakeTtsProvider audio = ttsProviders.get(0);

        llmProvider.simulateToken(llmTurn, "Short reply");
        llmProvider.simulateComplete(llmTurn, "length");
        llmProvider.simulateComplete(llmTurn, "length");
        llmProvider.simulateToken(llmTurn, "stale content");

        assertFalse(turnController.isActive());
        assertEquals(1, audio.flushCount);
        assertEquals(List.of("Short reply"), audio.receivedText);
        assertEquals(1, llmProvider.callCount);

        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "What comes next?");
        assertEquals(2, llmProvider.callCount);
        assertEquals("Short reply", llmProvider.lastMessages.get(1).getContent());
    }

    @Test
    void testTtsErrorFollowedByCompleteIsIgnored() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Hello");
        FakeTtsProvider tts = ttsProviders.get(0);
        
        tts.simulateError(tts.getCurrentTurnId(), new RuntimeException("TTS Error"));
        assertTrue(errorCodes.contains("tts_failed"));
        
        tts.simulateComplete(tts.getCurrentTurnId()); // should be ignored
        
        // it shouldn't log silent error because the terminal state is already true and it exited early.
        assertFalse(errorCodes.contains("tts_silent"));
    }

    @Test
    void testNewTurnAfterTtsFailure() {
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Turn 1");
        FakeTtsProvider tts1 = ttsProviders.get(0);
        
        tts1.simulateError(tts1.getCurrentTurnId(), new RuntimeException("TTS Error"));
        assertFalse(turnController.isActive());
        
        getSttProvider().simulatePartial(getSttProvider().getCurrentTurnId(), "Turn"); // simulate new activity
        getSttProvider().simulateFinal(getSttProvider().getCurrentTurnId(), "Turn 2");
        assertTrue(turnController.isActive());
        assertEquals(2, ttsProviders.size(), "Turn 2 should obtain a new provider instance");
        FakeTtsProvider tts2 = ttsProviders.get(1);
        
        assertNotSame(tts1, tts2);
        
        tts1.simulateError(tts1.getCurrentTurnId(), new RuntimeException("Another late error"));
        
        assertTrue(turnController.isActive(), "Turn 2 should still be active");
        assertFalse(tts2.isCancelled, "Turn 2 TTS should not be cancelled by Turn 1 error");
    }

    @Test
    void testPartialsDoNotInvokeLlm() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulatePartial(sttTurn, "Hello");
        getSttProvider().simulatePartial(sttTurn, "Hello, can");
        getSttProvider().simulatePartial(sttTurn, "Hello, can you");
        getSttProvider().simulatePartial(sttTurn, "Hello, can you hear me?");
        
        assertNull(llmProvider.lastInput, "Partials should not trigger LLM");
        
        getSttProvider().simulateFinal(sttTurn, "Hello, can you hear me?");
        assertEquals("Hello, can you hear me?", llmProvider.lastInput);
    }

    @Test
    void testOneFinalTranscript() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "What is my appointment tomorrow?");
        assertEquals("What is my appointment tomorrow?", llmProvider.lastInput);
        assertEquals(1, llmProvider.callCount); // Assuming FakeLlmProvider tracks calls
    }

    @Test
    void testDuplicateFinalEvent() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        assertEquals("Hello", llmProvider.lastInput);
        int initialCallCount = llmProvider.callCount;
        
        // Duplicate final event (no partials or speech_start in between)
        getSttProvider().simulateDuplicateFinal(sttTurn, "Hello");
        assertEquals(initialCallCount, llmProvider.callCount, "Duplicate final should not trigger LLM");
    }

    @Test
    void testSameTranscriptInSeparateTurns() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        assertEquals(1, llmProvider.callCount);
        
        // Simulate new turn activity (barge-in or just new partials)
        getSttProvider().simulatePartial(sttTurn, "H");
        getSttProvider().simulateFinal(sttTurn, "Hello");
        assertEquals(2, llmProvider.callCount, "Same transcript in separate turn should trigger LLM");
    }

    @Test
    void testEmptyTranscript() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "");
        assertNull(llmProvider.lastInput);
        assertEquals(0, llmProvider.callCount);
    }

    @Test
    void testWhitespaceTranscript() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "   ");
        assertNull(llmProvider.lastInput);
        assertEquals(0, llmProvider.callCount);
    }

    @Test
    void testSequentialTurns() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "Hello");
        getSttProvider().simulatePartial(sttTurn, "W"); // new turn activity
        getSttProvider().simulateFinal(sttTurn, "What can you do?");
        getSttProvider().simulatePartial(sttTurn, "T"); // new turn activity
        getSttProvider().simulateFinal(sttTurn, "Tell me about your services.");
        
        assertEquals(3, llmProvider.callCount);
        assertEquals("Tell me about your services.", llmProvider.lastInput);
    }

    @Test
    void testAgentRuntimeFirstTurn() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "What time do you open?");
        
        assertEquals(1, llmProvider.callCount);
        assertNotNull(llmProvider.lastMessages);
        assertEquals(1, llmProvider.lastMessages.size());
        assertEquals("What time do you open?", llmProvider.lastMessages.get(0).getContent());
        assertEquals("user", llmProvider.lastMessages.get(0).getRole());
        
        int llmTurn = llmProvider.getCurrentTurnId();
        llmProvider.simulateToken(llmTurn, "We ");
        llmProvider.simulateToken(llmTurn, "open at 9 AM.");
        llmProvider.simulateComplete(llmTurn);
    }
    
    @Test
    void testAgentRuntimeSecondTurn() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "What time do you open?");
        
        int llmTurn = llmProvider.getCurrentTurnId();
        llmProvider.simulateToken(llmTurn, "We open at 9 AM.");
        llmProvider.simulateComplete(llmTurn);
        
        getSttProvider().simulatePartial(sttTurn, "Are"); // new turn activity
        getSttProvider().simulateFinal(sttTurn, "Are you open Sunday?");
        
        assertEquals(2, llmProvider.callCount);
        assertNotNull(llmProvider.lastMessages);
        assertEquals(3, llmProvider.lastMessages.size());
        
        assertEquals("user", llmProvider.lastMessages.get(0).getRole());
        assertEquals("What time do you open?", llmProvider.lastMessages.get(0).getContent());
        
        assertEquals("assistant", llmProvider.lastMessages.get(1).getRole());
        assertEquals("We open at 9 AM.", llmProvider.lastMessages.get(1).getContent());
        
        assertEquals("user", llmProvider.lastMessages.get(2).getRole());
        assertEquals("Are you open Sunday?", llmProvider.lastMessages.get(2).getContent());
    }
    
    @Test
    void testAgentRuntimeBargeIn() {
        int sttTurn = getSttProvider().getCurrentTurnId();
        getSttProvider().simulateFinal(sttTurn, "What time do you open?");
        
        int llmTurn = llmProvider.getCurrentTurnId();
        llmProvider.simulateToken(llmTurn, "We ");
        llmProvider.simulateToken(llmTurn, "open at 9 ");
        // incomplete response
        
        getSttProvider().simulateSpeechStart(sttTurn); // barge-in
        
        sttProviders.get(sttProviders.size() - 1).simulateFinal(sttTurn, "Are you open Sunday?");
        
        assertEquals(2, llmProvider.callCount);
        assertNotNull(llmProvider.lastMessages);
        assertEquals(2, llmProvider.lastMessages.size(), "Incomplete assistant response should be omitted");
        
        assertEquals("user", llmProvider.lastMessages.get(0).getRole());
        assertEquals("What time do you open?", llmProvider.lastMessages.get(0).getContent());
        
        assertEquals("user", llmProvider.lastMessages.get(1).getRole());
        assertEquals("Are you open Sunday?", llmProvider.lastMessages.get(1).getContent());
    }

    // Test 1 — Timeout triggers reconnect
    @Test
    void testTimeoutTriggersReconnect() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        assertEquals(1, sttProviders.size());
        
        initialStt.simulateTimeout();
        
        Thread.sleep(300);
        
        assertEquals(2, sttProviders.size(), "STT provider should be re-created");
        FakeSttProvider newStt = getSttProvider();
        assertNotSame(initialStt, newStt);
        assertTrue(newStt.isStarted, "New STT should be started");
        assertFalse(isSessionClosed, "Session should remain open");
    }

    // Test 2 — Unexpected STT error triggers reconnect
    @Test
    void testErrorTriggersReconnect() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        initialStt.simulateError(initialStt.getCurrentTurnId(), new RuntimeException("Unexpected test error"));
        
        Thread.sleep(300);
        
        assertEquals(2, sttProviders.size());
        FakeSttProvider newStt = getSttProvider();
        assertNotSame(initialStt, newStt);
        assertTrue(newStt.isStarted);
        assertFalse(isSessionClosed);
    }

    // Test 3 — Duplicate failure events do not create multiple streams
    @Test
    void testDuplicateFailureEventsPrevented() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        
        initialStt.simulateTimeout();
        initialStt.simulateError(initialStt.getCurrentTurnId(), new RuntimeException("Follow up error"));
        
        Thread.sleep(300);
        
        assertEquals(2, sttProviders.size(), "Should only reconnect once for multiple failures");
    }

    // Test 4 — Stale callback is ignored
    @Test
    void testStaleCallbackIgnored() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        initialStt.simulateTimeout();
        Thread.sleep(300);
        
        assertEquals(2, sttProviders.size());
        
        initialStt.simulatePartial(1, "Late partial");
        initialStt.simulateFinal(1, "Late final");
        initialStt.simulateTimeout();
        
        Thread.sleep(300);
        
        assertEquals(2, sttProviders.size(), "Late timeout shouldn't trigger another reconnect");
        assertNull(llmProvider.lastInput, "Late final shouldn't trigger LLM");
    }

    // Test 5 — Session close prevents reconnect
    @Test
    void testSessionClosePreventsReconnect() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        
        // Next provider will fail to start, triggering an asynchronous attempt 2 with 500ms delay
        sttProviderFailOnNext = true;
        initialStt.simulateTimeout(); // Attempt 1 is synchronous, fails, schedules attempt 2.
        
        assertEquals(2, sttProviders.size(), "Attempt 1 should synchronously create a provider (which fails to start)");
        
        runtime.interrupt(); // close session immediately, should abort the scheduled attempt 2
        
        Thread.sleep(1500); // Wait past the 500ms delay
        
        assertEquals(2, sttProviders.size(), "Attempt 2 should have been aborted due to close");
    }

    // Test 6 & 7 & 8 — Reconnect failure retry & Audio reaches replacement
    @Test
    void testReconnectFailureAndRetryAndAudio() throws InterruptedException {
        FakeSttProvider initialStt = getSttProvider();
        
        sttProviderFailOnNext = true;
        initialStt.simulateTimeout(); // Attempt 1 fails, schedules attempt 2
        
        Thread.sleep(1500); // Wait for attempt 2 to execute (500ms delay)
        
        assertEquals(3, sttProviders.size(), "Attempt 2 should create a new provider");
        FakeSttProvider newStt = getSttProvider();
        assertTrue(newStt.isStarted);
        
        // Simulating audio reaching replacement
        newStt.simulateFinal(newStt.getCurrentTurnId(), "I am back");
        assertEquals("I am back", llmProvider.lastInput);
    }

    @Test
    void testDuplicateFinalTranscriptHandling() {
        FakeSttProvider initialStt = getSttProvider();
        
        initialStt.simulateFinal(1, "Hello there");
        assertEquals("Hello there", llmProvider.lastInput);
        
        llmProvider.lastInput = null; // Clear to detect duplicate
        
        initialStt.simulateDuplicateFinal(1, "Hello there");
        assertNull(llmProvider.lastInput, "Duplicate final transcript (same utterance ID) should be ignored");
        
        initialStt.simulateFinal(1, "Something else");
        assertEquals("Something else", llmProvider.lastInput, "Different text should be processed");
    }
}
