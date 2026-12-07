package com.voiceai.contact.domain.realtime.metrics;

import java.util.Objects;

/**
 * Immutable per-turn observation record matching the Voice AI metrics schema.
 * Supports RFC-4180 compliant CSV serialization.
 */
public record VoiceMetricsRecord(
        String schemaVersion,
        String runId,
        String testCaseId,
        String architectureVersion,
        String sessionId,
        String turnId,
        String agentId,
        String systemPromptVersion,
        String startedAt,
        String userSpeechStartAt,
        String userSpeechEndAt,
        String sttFinalAt,
        String intentClassifiedAt,
        String llmStartedAt,
        String llmFirstTokenAt,
        String llmCompletedAt,
        String ttsStartedAt,
        String ttsFirstChunkAt,
        String firstAssistantAudioPlayedAt,
        String ttsCompletedAt,
        String playbackCompletedAt,
        String sttModel,
        String sttLanguage,
        String sttMode,
        String ttsModel,
        String ttsLanguage,
        String ttsVoice,
        Double sttConnectionMs,
        Double sttFirstPartialMs,
        Double sttFinalMs,
        Double intentClassificationMs,
        Double extractionMs,
        Double routingMs,
        Double businessLogicMs,
        Boolean llmUsed,
        Double llmTimeToFirstTokenMs,
        Double llmTotalMs,
        Integer llmInputTokens,
        Integer llmOutputTokens,
        Boolean ttsCacheHit,
        Double ttsConnectionMs,
        Double ttsTimeToFirstChunkMs,
        Double ttsFirstAudioPlayedMs,
        Double ttsTotalMs,
        Double ttsPlaybackDurationMs,
        Integer ttsChunkCount,
        Double userSpeechEndToFinalTranscriptMs,
        Double userSpeechEndToFirstAssistantAudioMs,
        Double userSpeechEndToPlaybackCompleteMs,
        Double totalTurnMs,
        String inputLanguageExpected,
        String inputLanguageDetected,
        String outputLanguageExpected,
        String outputLanguageDetected,
        String expectedIntent,
        String detectedIntent,
        Boolean terminationExpected,
        Boolean terminationRequestedExplicitly,
        Boolean sessionClosed,
        Boolean turnSuccess,
        String turnErrorStage,
        String errorCode,
        Integer transcriptLength,
        String sanitizedTranscript
) {

    public static final String SCHEMA_VERSION = "1.0.0";

    public static final String CSV_HEADER =
            "schemaVersion," +
            "runId," +
            "testCaseId," +
            "architectureVersion," +
            "sessionId," +
            "turnId," +
            "agentId," +
            "systemPromptVersion," +
            "startedAt," +
            "userSpeechStartAt," +
            "userSpeechEndAt," +
            "sttFinalAt," +
            "intentClassifiedAt," +
            "llmStartedAt," +
            "llmFirstTokenAt," +
            "llmCompletedAt," +
            "ttsStartedAt," +
            "ttsFirstChunkAt," +
            "firstAssistantAudioPlayedAt," +
            "ttsCompletedAt," +
            "playbackCompletedAt," +
            "sttModel," +
            "sttLanguage," +
            "sttMode," +
            "ttsModel," +
            "ttsLanguage," +
            "ttsVoice," +
            "sttConnectionMs," +
            "sttFirstPartialMs," +
            "sttFinalMs," +
            "intentClassificationMs," +
            "extractionMs," +
            "routingMs," +
            "businessLogicMs," +
            "llmUsed," +
            "llmTimeToFirstTokenMs," +
            "llmTotalMs," +
            "llmInputTokens," +
            "llmOutputTokens," +
            "ttsCacheHit," +
            "ttsConnectionMs," +
            "ttsTimeToFirstChunkMs," +
            "ttsFirstAudioPlayedMs," +
            "ttsTotalMs," +
            "ttsPlaybackDurationMs," +
            "ttsChunkCount," +
            "userSpeechEndToFinalTranscriptMs," +
            "userSpeechEndToFirstAssistantAudioMs," +
            "userSpeechEndToPlaybackCompleteMs," +
            "totalTurnMs," +
            "inputLanguageExpected," +
            "inputLanguageDetected," +
            "outputLanguageExpected," +
            "outputLanguageDetected," +
            "expectedIntent," +
            "detectedIntent," +
            "terminationExpected," +
            "terminationRequestedExplicitly," +
            "sessionClosed," +
            "turnSuccess," +
            "turnErrorStage," +
            "errorCode," +
            "transcriptLength," +
            "sanitizedTranscript";

    /**
     * Converts this record into a single RFC-4180 compliant CSV line.
     */
    public String toCsvRow() {
        StringBuilder sb = new StringBuilder(512);
        appendField(sb, schemaVersion);
        appendField(sb, runId);
        appendField(sb, testCaseId);
        appendField(sb, architectureVersion);
        appendField(sb, sessionId);
        appendField(sb, turnId);
        appendField(sb, agentId);
        appendField(sb, systemPromptVersion);
        appendField(sb, startedAt);
        appendField(sb, userSpeechStartAt);
        appendField(sb, userSpeechEndAt);
        appendField(sb, sttFinalAt);
        appendField(sb, intentClassifiedAt);
        appendField(sb, llmStartedAt);
        appendField(sb, llmFirstTokenAt);
        appendField(sb, llmCompletedAt);
        appendField(sb, ttsStartedAt);
        appendField(sb, ttsFirstChunkAt);
        appendField(sb, firstAssistantAudioPlayedAt);
        appendField(sb, ttsCompletedAt);
        appendField(sb, playbackCompletedAt);
        appendField(sb, sttModel);
        appendField(sb, sttLanguage);
        appendField(sb, sttMode);
        appendField(sb, ttsModel);
        appendField(sb, ttsLanguage);
        appendField(sb, ttsVoice);
        appendDouble(sb, sttConnectionMs);
        appendDouble(sb, sttFirstPartialMs);
        appendDouble(sb, sttFinalMs);
        appendDouble(sb, intentClassificationMs);
        appendDouble(sb, extractionMs);
        appendDouble(sb, routingMs);
        appendDouble(sb, businessLogicMs);
        appendBoolean(sb, llmUsed);
        appendDouble(sb, llmTimeToFirstTokenMs);
        appendDouble(sb, llmTotalMs);
        appendInteger(sb, llmInputTokens);
        appendInteger(sb, llmOutputTokens);
        appendBoolean(sb, ttsCacheHit);
        appendDouble(sb, ttsConnectionMs);
        appendDouble(sb, ttsTimeToFirstChunkMs);
        appendDouble(sb, ttsFirstAudioPlayedMs);
        appendDouble(sb, ttsTotalMs);
        appendDouble(sb, ttsPlaybackDurationMs);
        appendInteger(sb, ttsChunkCount);
        appendDouble(sb, userSpeechEndToFinalTranscriptMs);
        appendDouble(sb, userSpeechEndToFirstAssistantAudioMs);
        appendDouble(sb, userSpeechEndToPlaybackCompleteMs);
        appendDouble(sb, totalTurnMs);
        appendField(sb, inputLanguageExpected);
        appendField(sb, inputLanguageDetected);
        appendField(sb, outputLanguageExpected);
        appendField(sb, outputLanguageDetected);
        appendField(sb, expectedIntent);
        appendField(sb, detectedIntent);
        appendBoolean(sb, terminationExpected);
        appendBoolean(sb, terminationRequestedExplicitly);
        appendBoolean(sb, sessionClosed);
        appendBoolean(sb, turnSuccess);
        appendField(sb, turnErrorStage);
        appendField(sb, errorCode);
        appendInteger(sb, transcriptLength);
        appendFieldLast(sb, sanitizedTranscript);
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String val) {
        if (val != null) {
            sb.append(escapeCsv(val));
        }
        sb.append(',');
    }

    private static void appendFieldLast(StringBuilder sb, String val) {
        if (val != null) {
            sb.append(escapeCsv(val));
        }
    }

    private static void appendDouble(StringBuilder sb, Double val) {
        if (val != null && !val.isNaN() && !val.isInfinite()) {
            sb.append(String.format(java.util.Locale.US, "%.2f", val));
        }
        sb.append(',');
    }

    private static void appendInteger(StringBuilder sb, Integer val) {
        if (val != null) {
            sb.append(val);
        }
        sb.append(',');
    }

    private static void appendBoolean(StringBuilder sb, Boolean val) {
        if (val != null) {
            sb.append(val ? "true" : "false");
        }
        sb.append(',');
    }

    public static String escapeCsv(String val) {
        if (val == null) return "";
        if (val.contains(",") || val.contains("\"") || val.contains("\n") || val.contains("\r")) {
            return "\"" + val.replace("\"", "\"\"") + "\"";
        }
        return val;
    }
}
