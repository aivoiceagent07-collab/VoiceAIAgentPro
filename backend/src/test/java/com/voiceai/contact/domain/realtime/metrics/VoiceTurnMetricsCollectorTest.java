package com.voiceai.contact.domain.realtime.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoiceTurnMetricsCollectorTest {

    @Test
    @DisplayName("Complete turn lifecycle computes non-overlapping monotonic latencies correctly")
    void testSuccessfulTurnLifecycle() throws InterruptedException {
        VoiceTurnMetricsCollector collector = new VoiceTurnMetricsCollector(
                "1.0.0", "run-100", "TC-E2E-01", "v2-streaming", "ws-sess-1", "turn-1", "agent-1", "1.0"
        );
        collector.setConfig("saaras:v3-realtime", "en-IN", "transcribe", "bulbul:v3", "en-IN", "ananya");

        collector.recordUserSpeechStart();
        Thread.sleep(10);
        collector.recordFirstPartialTranscript();
        Thread.sleep(10);
        collector.recordUserSpeechEnd();
        Thread.sleep(15);
        collector.recordSttFinal("Hello, I need an appointment", "en-IN", true);

        collector.recordIntentClassified("CONTINUE_CONVERSATION", false, 4.5);

        collector.recordLlmStart();
        Thread.sleep(10);
        collector.recordLlmFirstToken();
        Thread.sleep(15);
        collector.recordLlmComplete(12);

        collector.recordTtsStart();
        Thread.sleep(10);
        collector.recordTtsAudioChunk(3200); // 100ms of audio at 32kB/s
        Thread.sleep(10);
        collector.recordTtsComplete();

        collector.recordFirstAssistantAudioPlayed();
        Thread.sleep(10);
        collector.recordPlaybackComplete();

        VoiceMetricsRecord record = collector.completeSuccess();

        assertNotNull(record);
        assertTrue(collector.isFinalized());
        assertEquals("1.0.0", record.schemaVersion());
        assertEquals("run-100", record.runId());
        assertEquals("TC-E2E-01", record.testCaseId());
        assertEquals("v2-streaming", record.architectureVersion());
        assertEquals("ws-sess-1", record.sessionId());
        assertEquals("turn-1", record.turnId());

        assertTrue(record.turnSuccess());
        assertEquals("NONE", record.turnErrorStage());
        assertEquals("saaras:v3-realtime", record.sttModel());
        assertEquals("transcribe", record.sttMode());
        assertEquals("bulbul:v3", record.ttsModel());

        // Verify latencies are positive and monotonic
        assertNotNull(record.sttFirstPartialMs());
        assertTrue(record.sttFirstPartialMs() >= 5.0, "sttFirstPartialMs should be >= 5ms");

        assertNotNull(record.sttFinalMs());
        assertTrue(record.sttFinalMs() >= 10.0, "sttFinalMs should be >= 10ms");
        assertEquals(record.sttFinalMs(), record.userSpeechEndToFinalTranscriptMs());

        assertNotNull(record.llmTimeToFirstTokenMs());
        assertTrue(record.llmTimeToFirstTokenMs() >= 5.0, "llmTimeToFirstTokenMs should be >= 5ms");

        assertNotNull(record.llmTotalMs());
        assertTrue(record.llmTotalMs() >= record.llmTimeToFirstTokenMs(), "llmTotalMs >= llmTimeToFirstTokenMs");

        assertNotNull(record.ttsTimeToFirstChunkMs());
        assertTrue(record.ttsTimeToFirstChunkMs() >= 5.0, "ttsTimeToFirstChunkMs should be >= 5ms");

        assertNotNull(record.ttsFirstAudioPlayedMs());
        assertTrue(record.ttsFirstAudioPlayedMs() >= record.sttFinalMs(), "first audio played >= stt final");

        assertNotNull(record.userSpeechEndToPlaybackCompleteMs());
        assertTrue(record.userSpeechEndToPlaybackCompleteMs() >= record.ttsFirstAudioPlayedMs());

        assertNotNull(record.totalTurnMs());
        assertTrue(record.totalTurnMs() >= record.userSpeechEndToPlaybackCompleteMs());

        assertEquals(28, record.transcriptLength());
        assertEquals("Hello, I need an appointment", record.sanitizedTranscript());
    }

    @Test
    @DisplayName("Duplicate turn completion is suppressed and returns null")
    void testDuplicateTurnCompletionSuppressed() {
        VoiceTurnMetricsCollector collector = new VoiceTurnMetricsCollector(
                "1.0.0", "run-100", "TC-DUP-01", "v2-streaming", "ws-sess-1", "turn-1", "agent-1", "1.0"
        );
        collector.recordUserSpeechStart();
        collector.recordUserSpeechEnd();

        VoiceMetricsRecord first = collector.completeSuccess();
        assertNotNull(first);
        assertTrue(collector.isFinalized());

        VoiceMetricsRecord second = collector.completeSuccess();
        assertNull(second, "Second completeSuccess must return null");

        VoiceMetricsRecord third = collector.cancel("BARGE_IN");
        assertNull(third, "Cancel after completion must return null");
    }

    @Test
    @DisplayName("Interrupted / Barge-in turn records turnSuccess = false with BARGE_IN stage")
    void testInterruptedBargeInTurn() {
        VoiceTurnMetricsCollector collector = new VoiceTurnMetricsCollector(
                "1.0.0", "run-100", "TC-BARGE-01", "v2-streaming", "ws-sess-1", "turn-2", "agent-1", "1.0"
        );
        collector.recordUserSpeechStart();
        collector.recordUserSpeechEnd();
        collector.recordSttFinal("Book an ortho", "en-IN", false);
        collector.recordTtsStart();

        // User speaks and interrupts
        VoiceMetricsRecord record = collector.cancel("BARGE_IN");

        assertNotNull(record);
        assertFalse(record.turnSuccess());
        assertEquals("BARGE_IN", record.turnErrorStage());
        assertNull(record.firstAssistantAudioPlayedAt());
        assertNull(record.ttsFirstAudioPlayedMs());
    }

    @Test
    @DisplayName("Failed turn records error stage and error code")
    void testFailedTurn() {
        VoiceTurnMetricsCollector collector = new VoiceTurnMetricsCollector(
                "1.0.0", "run-100", "TC-FAIL-01", "v2-streaming", "ws-sess-1", "turn-3", "agent-1", "1.0"
        );
        collector.recordUserSpeechStart();
        collector.recordUserSpeechEnd();

        VoiceMetricsRecord record = collector.fail("STT", "stt_timeout", "Provider timeout");

        assertNotNull(record);
        assertFalse(record.turnSuccess());
        assertEquals("STT", record.turnErrorStage());
        assertEquals("stt_timeout", record.errorCode());
        assertNull(record.llmStartedAt());
        assertNull(record.ttsStartedAt());
    }

    @Test
    @DisplayName("Cache hit flag correctly captured")
    void testCacheHitFlag() {
        VoiceTurnMetricsCollector collector = new VoiceTurnMetricsCollector(
                "1.0.0", "run-100", "TC-CACHE-01", "v2-streaming", "ws-sess-1", "turn-4", "agent-1", "1.0"
        );
        collector.setTtsCacheHit(true);
        VoiceMetricsRecord record = collector.completeSuccess();

        assertNotNull(record);
        assertTrue(record.ttsCacheHit());
    }
}
