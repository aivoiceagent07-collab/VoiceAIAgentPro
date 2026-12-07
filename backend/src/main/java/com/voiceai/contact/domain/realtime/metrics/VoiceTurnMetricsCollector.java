package com.voiceai.contact.domain.realtime.metrics;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe per-turn latency metrics collector.
 * Captures monotonic nanosecond timestamps for accurate duration calculations
 * and wall-clock ISO 8601 timestamps for audit logging.
 * Enforces single finalization so each turn generates exactly one CSV row.
 */
public class VoiceTurnMetricsCollector {

    private final String schemaVersion;
    private final String runId;
    private final String testCaseId;
    private final String architectureVersion;
    private final String sessionId;
    private final String turnId;
    private final String agentId;
    private final String systemPromptVersion;

    // Config metadata
    private String sttModel;
    private String sttLanguage;
    private String sttMode;
    private String ttsModel;
    private String ttsLanguage;
    private String ttsVoice;

    // Monotonic timers (nanoseconds)
    private final long startNanos;
    private long userSpeechStartNanos = -1;
    private long userSpeechEndNanos = -1;
    private long sttConnectionNanos = -1;
    private long firstPartialNanos = -1;
    private long sttFinalNanos = -1;
    private long intentClassifiedNanos = -1;
    private long llmStartedNanos = -1;
    private long llmFirstTokenNanos = -1;
    private volatile long llmCompletedNanos = -1;
    private long ttsStartedNanos = -1;
    private long ttsFirstChunkNanos = -1;
    private long firstAssistantAudioPlayedNanos = -1;
    private long ttsCompletedNanos = -1;
    private long playbackCompletedNanos = -1;
    private long terminalNanos = -1;

    // Wall-clock timestamps (ISO 8601 UTC)
    private final String startedAt;
    private volatile String userSpeechStartAt;
    private volatile String userSpeechEndAt;
    private volatile String sttFinalAt;
    private volatile String intentClassifiedAt;
    private volatile String llmStartedAt;
    private volatile String llmFirstTokenAt;
    private volatile String llmCompletedAt;
    private volatile String ttsStartedAt;
    private volatile String ttsFirstChunkAt;
    private volatile String firstAssistantAudioPlayedAt;
    private volatile String ttsCompletedAt;
    private volatile String playbackCompletedAt;

    // Explicit component durations (if provided externally)
    private volatile Double sttConnectionMs;
    private volatile Double intentClassificationMs;
    private volatile Double extractionMs;
    private volatile Double routingMs;
    private volatile Double businessLogicMs;

    // LLM metrics
    private volatile Boolean llmUsed = false;
    private final AtomicInteger llmInputTokens = new AtomicInteger(0);
    private final AtomicInteger llmOutputTokens = new AtomicInteger(0);

    // TTS metrics
    private volatile Boolean ttsCacheHit = false;
    private volatile Double ttsConnectionMs;
    private final AtomicInteger ttsChunkCount = new AtomicInteger(0);
    private final AtomicLong ttsTotalAudioBytes = new AtomicLong(0);

    // Multilingual & Intent metadata
    private volatile String inputLanguageExpected;
    private volatile String inputLanguageDetected;
    private volatile String outputLanguageExpected;
    private volatile String outputLanguageDetected;
    private volatile String expectedIntent;
    private volatile String detectedIntent;
    private volatile Boolean terminationExpected;
    private volatile Boolean terminationRequestedExplicitly;
    private volatile Boolean sessionClosed = false;

    // Turn outcome
    private volatile Boolean turnSuccess = false;
    private volatile String turnErrorStage = "NONE";
    private volatile String errorCode;
    private volatile Integer transcriptLength;
    private volatile String sanitizedTranscript;

    private final AtomicBoolean finalized = new AtomicBoolean(false);

    public VoiceTurnMetricsCollector(
            String schemaVersion,
            String runId,
            String testCaseId,
            String architectureVersion,
            String sessionId,
            String turnId,
            String agentId,
            String systemPromptVersion) {
        this.schemaVersion = schemaVersion;
        this.runId = runId;
        this.testCaseId = testCaseId;
        this.architectureVersion = architectureVersion;
        this.sessionId = sessionId;
        this.turnId = turnId;
        this.agentId = agentId;
        this.systemPromptVersion = systemPromptVersion;
        this.startNanos = System.nanoTime();
        this.startedAt = nowIso();
    }

    private static String nowIso() {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.now());
    }

    public void setConfig(String sttModel, String sttLanguage, String sttMode,
                          String ttsModel, String ttsLanguage, String ttsVoice) {
        this.sttModel = sttModel;
        this.sttLanguage = sttLanguage;
        this.sttMode = sttMode;
        this.ttsModel = ttsModel;
        this.ttsLanguage = ttsLanguage;
        this.ttsVoice = ttsVoice;
        this.inputLanguageExpected = sttLanguage;
        this.outputLanguageExpected = ttsLanguage;
    }

    public void recordUserSpeechStart() {
        if (userSpeechStartNanos < 0) {
            this.userSpeechStartNanos = System.nanoTime();
            this.userSpeechStartAt = nowIso();
        }
    }

    public void recordUserSpeechEnd() {
        if (userSpeechEndNanos < 0) {
            this.userSpeechEndNanos = System.nanoTime();
            this.userSpeechEndAt = nowIso();
        }
    }

    public void recordSttConnectionTime(double durationMs) {
        this.sttConnectionMs = durationMs;
        this.sttConnectionNanos = System.nanoTime();
    }

    public void recordFirstPartialTranscript() {
        if (firstPartialNanos < 0) {
            this.firstPartialNanos = System.nanoTime();
        }
        if (userSpeechStartNanos < 0) {
            // Fallback if VAD speech start was not explicitly fired
            recordUserSpeechStart();
        }
    }

    public void recordSttFinal(String transcriptText, String detectedLang, boolean logSanitized) {
        if (sttFinalNanos < 0) {
            this.sttFinalNanos = System.nanoTime();
            this.sttFinalAt = nowIso();
        }
        if (userSpeechEndNanos < 0) {
            // Fallback: If VAD speech end was missing, record monotonic timestamp at arrival
            recordUserSpeechEnd();
        }
        if (transcriptText != null) {
            this.transcriptLength = transcriptText.length();
            if (logSanitized) {
                // Sanitize transcript by removing newlines and commas if necessary
                this.sanitizedTranscript = transcriptText.replaceAll("[\\r\\n]+", " ").trim();
            }
        }
        if (detectedLang != null && !detectedLang.isEmpty()) {
            this.inputLanguageDetected = detectedLang;
        }
    }

    public void recordIntentClassified(String intent, boolean isExplicitClose, double durationMs) {
        this.intentClassifiedNanos = System.nanoTime();
        this.intentClassifiedAt = nowIso();
        this.detectedIntent = intent;
        this.terminationRequestedExplicitly = isExplicitClose;
        this.intentClassificationMs = durationMs;
        if (isExplicitClose) {
            this.terminationExpected = true;
        }
    }

    public void recordLlmStart() {
        this.llmUsed = true;
        this.llmStartedNanos = System.nanoTime();
        this.llmStartedAt = nowIso();
    }

    public void recordLlmFirstToken() {
        if (llmFirstTokenNanos < 0) {
            this.llmFirstTokenNanos = System.nanoTime();
            this.llmFirstTokenAt = nowIso();
        }
    }

    public void recordLlmComplete(Integer outputTokenCount) {
        if (llmCompletedNanos < 0) {
            this.llmCompletedNanos = System.nanoTime();
            this.llmCompletedAt = nowIso();
            if (outputTokenCount != null && outputTokenCount > 0) this.llmOutputTokens.set(outputTokenCount);
        }
    }

    public boolean hasLlmCompleted() {
        return llmCompletedNanos >= 0;
    }

    public void recordTtsStart() {
        this.ttsStartedNanos = System.nanoTime();
        this.ttsStartedAt = nowIso();
    }

    public void recordTtsConnectionTime(double durationMs) {
        this.ttsConnectionMs = durationMs;
    }

    public void recordTtsAudioChunk(int bytes) {
        if (ttsFirstChunkNanos < 0) {
            this.ttsFirstChunkNanos = System.nanoTime();
            this.ttsFirstChunkAt = nowIso();
        }
        this.ttsChunkCount.incrementAndGet();
        this.ttsTotalAudioBytes.addAndGet(bytes);
    }

    public void recordTtsComplete() {
        if (ttsCompletedNanos < 0) {
            this.ttsCompletedNanos = System.nanoTime();
            this.ttsCompletedAt = nowIso();
        }
    }

    public void recordFirstAssistantAudioPlayed() {
        if (firstAssistantAudioPlayedNanos < 0) {
            this.firstAssistantAudioPlayedNanos = System.nanoTime();
            this.firstAssistantAudioPlayedAt = nowIso();
        }
    }

    public void recordPlaybackComplete() {
        if (playbackCompletedNanos < 0) {
            this.playbackCompletedNanos = System.nanoTime();
            this.playbackCompletedAt = nowIso();
        }
    }

    public void setSessionClosed(boolean closed) {
        this.sessionClosed = closed;
    }

    public void setExtractionMs(double ms) {
        this.extractionMs = ms;
    }

    public void setRoutingMs(double ms) {
        this.routingMs = ms;
    }

    public void setBusinessLogicMs(double ms) {
        this.businessLogicMs = ms;
    }

    public void setTtsCacheHit(boolean hit) {
        this.ttsCacheHit = hit;
    }

    public void setExpectedIntent(String expected) {
        this.expectedIntent = expected;
    }

    public void setOutputLanguageDetected(String lang) {
        this.outputLanguageDetected = lang;
    }

    /**
     * Mark the turn as successfully completed.
     * Guaranteed single-execution.
     */
    public VoiceMetricsRecord completeSuccess() {
        if (finalized.compareAndSet(false, true)) {
            this.terminalNanos = System.nanoTime();
            this.turnSuccess = true;
            this.turnErrorStage = "NONE";
            return buildRecord();
        }
        return null;
    }

    /**
     * Mark the turn as cancelled/interrupted (e.g. barge-in or session close).
     * Guaranteed single-execution.
     */
    public VoiceMetricsRecord cancel(String reason) {
        if (finalized.compareAndSet(false, true)) {
            this.terminalNanos = System.nanoTime();
            this.turnSuccess = false;
            this.turnErrorStage = (reason != null && !reason.isEmpty()) ? reason : "CANCELLED";
            return buildRecord();
        }
        return null;
    }

    /**
     * Mark the turn as failed with error details.
     * Guaranteed single-execution.
     */
    public VoiceMetricsRecord fail(String errorStage, String code, String message) {
        if (finalized.compareAndSet(false, true)) {
            this.terminalNanos = System.nanoTime();
            this.turnSuccess = false;
            this.turnErrorStage = (errorStage != null && !errorStage.isEmpty()) ? errorStage : "UNKNOWN";
            this.errorCode = code;
            return buildRecord();
        }
        return null;
    }

    public boolean isFinalized() {
        return finalized.get();
    }

    public String getTurnId() {
        return turnId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public VoiceMetricsRecord buildRecord() {
        long termNanos = terminalNanos > 0 ? terminalNanos : System.nanoTime();

        // 1. sttFirstPartialMs: User speech start to first partial transcript
        Double sttFirstPartialMs = (userSpeechStartNanos > 0 && firstPartialNanos > 0 && firstPartialNanos >= userSpeechStartNanos)
                ? (firstPartialNanos - userSpeechStartNanos) / 1_000_000.0 : null;

        // 2. sttFinalMs: User speech end to receipt of final STT transcript
        Double sttFinalMs = (userSpeechEndNanos > 0 && sttFinalNanos > 0 && sttFinalNanos >= userSpeechEndNanos)
                ? (sttFinalNanos - userSpeechEndNanos) / 1_000_000.0 : null;

        // 3. llmTimeToFirstTokenMs: LLM request start to first generated token
        Double llmTimeToFirstTokenMs = (llmStartedNanos > 0 && llmFirstTokenNanos > 0 && llmFirstTokenNanos >= llmStartedNanos)
                ? (llmFirstTokenNanos - llmStartedNanos) / 1_000_000.0 : null;

        // 4. llmTotalMs: LLM request start to generation completion
        Double llmTotalMs = (llmStartedNanos > 0 && llmCompletedNanos > 0 && llmCompletedNanos >= llmStartedNanos)
                ? (llmCompletedNanos - llmStartedNanos) / 1_000_000.0 : null;

        // 5. ttsTimeToFirstChunkMs: TTS request start to first audio chunk received
        Double ttsTimeToFirstChunkMs = (ttsStartedNanos > 0 && ttsFirstChunkNanos > 0 && ttsFirstChunkNanos >= ttsStartedNanos)
                ? (ttsFirstChunkNanos - ttsStartedNanos) / 1_000_000.0 : null;

        // 6. ttsFirstAudioPlayedMs: User speech end to first assistant audio actually played
        Double ttsFirstAudioPlayedMs = (userSpeechEndNanos > 0 && firstAssistantAudioPlayedNanos > 0 && firstAssistantAudioPlayedNanos >= userSpeechEndNanos)
                ? (firstAssistantAudioPlayedNanos - userSpeechEndNanos) / 1_000_000.0 : null;

        // 7. ttsTotalMs: TTS request start to TTS complete
        Double ttsTotalMs = (ttsStartedNanos > 0 && ttsCompletedNanos > 0 && ttsCompletedNanos >= ttsStartedNanos)
                ? (ttsCompletedNanos - ttsStartedNanos) / 1_000_000.0 : null;

        // 8. ttsPlaybackDurationMs: calculated from generated PCM16 audio bytes (16kHz mono = 32000 bytes/sec)
        // or monotonic playback duration if both firstAudioPlayed and playbackComplete are available
        Double ttsPlaybackDurationMs = null;
        if (firstAssistantAudioPlayedNanos > 0 && playbackCompletedNanos > 0 && playbackCompletedNanos >= firstAssistantAudioPlayedNanos) {
            ttsPlaybackDurationMs = (playbackCompletedNanos - firstAssistantAudioPlayedNanos) / 1_000_000.0;
        } else if (ttsTotalAudioBytes.get() > 0) {
            ttsPlaybackDurationMs = (ttsTotalAudioBytes.get() * 1000.0) / 32000.0;
        }

        // 9. userSpeechEndToFinalTranscriptMs: same definition as sttFinalMs
        Double userSpeechEndToFinalTranscriptMs = sttFinalMs;

        // 10. userSpeechEndToFirstAssistantAudioMs: First assistant playback timestamp minus user speech end timestamp
        Double userSpeechEndToFirstAssistantAudioMs = ttsFirstAudioPlayedMs;

        // 11. userSpeechEndToPlaybackCompleteMs: Playback completion timestamp minus user speech end timestamp
        Double userSpeechEndToPlaybackCompleteMs = (userSpeechEndNanos > 0 && playbackCompletedNanos > 0 && playbackCompletedNanos >= userSpeechEndNanos)
                ? (playbackCompletedNanos - userSpeechEndNanos) / 1_000_000.0 : null;

        // 12. totalTurnMs: Turn lifecycle start to terminal event
        Double totalTurnMs = (termNanos >= startNanos) ? (termNanos - startNanos) / 1_000_000.0 : null;

        return new VoiceMetricsRecord(
                schemaVersion,
                runId,
                testCaseId,
                architectureVersion,
                sessionId,
                turnId,
                agentId,
                systemPromptVersion,
                startedAt,
                userSpeechStartAt,
                userSpeechEndAt,
                sttFinalAt,
                intentClassifiedAt,
                llmStartedAt,
                llmFirstTokenAt,
                llmCompletedAt,
                ttsStartedAt,
                ttsFirstChunkAt,
                firstAssistantAudioPlayedAt,
                ttsCompletedAt,
                playbackCompletedAt,
                sttModel,
                sttLanguage,
                sttMode,
                ttsModel,
                ttsLanguage,
                ttsVoice,
                sttConnectionMs,
                sttFirstPartialMs,
                sttFinalMs,
                intentClassificationMs,
                extractionMs,
                routingMs,
                businessLogicMs,
                llmUsed,
                llmTimeToFirstTokenMs,
                llmTotalMs,
                llmInputTokens.get() > 0 ? llmInputTokens.get() : null,
                llmOutputTokens.get() > 0 ? llmOutputTokens.get() : null,
                ttsCacheHit,
                ttsConnectionMs,
                ttsTimeToFirstChunkMs,
                ttsFirstAudioPlayedMs,
                ttsTotalMs,
                ttsPlaybackDurationMs,
                ttsChunkCount.get() > 0 ? ttsChunkCount.get() : null,
                userSpeechEndToFinalTranscriptMs,
                userSpeechEndToFirstAssistantAudioMs,
                userSpeechEndToPlaybackCompleteMs,
                totalTurnMs,
                inputLanguageExpected,
                inputLanguageDetected,
                outputLanguageExpected,
                outputLanguageDetected,
                expectedIntent,
                detectedIntent,
                terminationExpected,
                terminationRequestedExplicitly,
                sessionClosed,
                turnSuccess,
                turnErrorStage,
                errorCode,
                transcriptLength,
                sanitizedTranscript
        );
    }
}
