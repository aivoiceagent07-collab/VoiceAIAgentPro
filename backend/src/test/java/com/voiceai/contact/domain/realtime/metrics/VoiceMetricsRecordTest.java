package com.voiceai.contact.domain.realtime.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoiceMetricsRecordTest {

    @Test
    @DisplayName("CSV header contains expected columns in exact schema order")
    void testCsvHeaderColumns() {
        String header = VoiceMetricsRecord.CSV_HEADER;
        String[] cols = header.split(",");

        assertEquals(64, cols.length, "Schema must have exactly 64 columns");
        assertEquals("schemaVersion", cols[0]);
        assertEquals("runId", cols[1]);
        assertEquals("testCaseId", cols[2]);
        assertEquals("architectureVersion", cols[3]);
        assertEquals("sessionId", cols[4]);
        assertEquals("turnId", cols[5]);
        assertEquals("agentId", cols[6]);
        assertEquals("systemPromptVersion", cols[7]);
        assertEquals("startedAt", cols[8]);
        assertEquals("userSpeechStartAt", cols[9]);
        assertEquals("userSpeechEndAt", cols[10]);
        assertEquals("sttFinalAt", cols[11]);
        assertEquals("intentClassifiedAt", cols[12]);
        assertEquals("llmStartedAt", cols[13]);
        assertEquals("llmFirstTokenAt", cols[14]);
        assertEquals("llmCompletedAt", cols[15]);
        assertEquals("ttsStartedAt", cols[16]);
        assertEquals("ttsFirstChunkAt", cols[17]);
        assertEquals("firstAssistantAudioPlayedAt", cols[18]);
        assertEquals("ttsCompletedAt", cols[19]);
        assertEquals("playbackCompletedAt", cols[20]);
        assertEquals("sttModel", cols[21]);
        assertEquals("sttLanguage", cols[22]);
        assertEquals("sttMode", cols[23]);
        assertEquals("ttsModel", cols[24]);
        assertEquals("ttsLanguage", cols[25]);
        assertEquals("ttsVoice", cols[26]);
        assertEquals("sttConnectionMs", cols[27]);
        assertEquals("sttFirstPartialMs", cols[28]);
        assertEquals("sttFinalMs", cols[29]);
        assertEquals("intentClassificationMs", cols[30]);
        assertEquals("extractionMs", cols[31]);
        assertEquals("routingMs", cols[32]);
        assertEquals("businessLogicMs", cols[33]);
        assertEquals("llmUsed", cols[34]);
        assertEquals("llmTimeToFirstTokenMs", cols[35]);
        assertEquals("llmTotalMs", cols[36]);
        assertEquals("llmInputTokens", cols[37]);
        assertEquals("llmOutputTokens", cols[38]);
        assertEquals("ttsCacheHit", cols[39]);
        assertEquals("ttsConnectionMs", cols[40]);
        assertEquals("ttsTimeToFirstChunkMs", cols[41]);
        assertEquals("ttsFirstAudioPlayedMs", cols[42]);
        assertEquals("ttsTotalMs", cols[43]);
        assertEquals("ttsPlaybackDurationMs", cols[44]);
        assertEquals("ttsChunkCount", cols[45]);
        assertEquals("userSpeechEndToFinalTranscriptMs", cols[46]);
        assertEquals("userSpeechEndToFirstAssistantAudioMs", cols[47]);
        assertEquals("userSpeechEndToPlaybackCompleteMs", cols[48]);
        assertEquals("totalTurnMs", cols[49]);
        assertEquals("inputLanguageExpected", cols[50]);
        assertEquals("inputLanguageDetected", cols[51]);
        assertEquals("outputLanguageExpected", cols[52]);
        assertEquals("outputLanguageDetected", cols[53]);
        assertEquals("expectedIntent", cols[54]);
        assertEquals("detectedIntent", cols[55]);
        assertEquals("terminationExpected", cols[56]);
        assertEquals("terminationRequestedExplicitly", cols[57]);
        assertEquals("sessionClosed", cols[58]);
        assertEquals("turnSuccess", cols[59]);
        assertEquals("turnErrorStage", cols[60]);
        assertEquals("errorCode", cols[61]);
        assertEquals("transcriptLength", cols[62]);
        assertEquals("sanitizedTranscript", cols[63]);
    }

    @Test
    @DisplayName("Missing metrics serialize as empty strings, never as 0 or null")
    void testMissingMetricsAreEmptyNotZero() {
        VoiceMetricsRecord record = new VoiceMetricsRecord(
                "1.0.0", "run-1", "TC-01", "v2-streaming", "ws-123", "turn-1", "agent-1", "1.0",
                "2026-10-11T20:00:00Z", null, null, null, null,
                null, null, null, null, null,
                null, null, null,
                "saaras:v3-realtime", "en-IN", "transcribe", "bulbul:v3", "en-IN", "ananya",
                null, null, null, null, null, null, null,
                false, null, null, null, null,
                false, null, null, null, null, null, null,
                null, null, null, 150.0,
                "en-IN", null, "en-IN", null,
                null, null, null, null, false,
                false, "CANCELLED", null, null, null
        );

        String row = record.toCsvRow();
        String[] fields = row.split(",", -1);

        assertEquals(64, fields.length);
        assertEquals("1.0.0", fields[0]);
        assertEquals("run-1", fields[1]);
        assertEquals("TC-01", fields[2]);
        assertEquals("v2-streaming", fields[3]);
        assertEquals("ws-123", fields[4]);
        assertEquals("turn-1", fields[5]);
        // userSpeechStartAt should be empty string
        assertEquals("", fields[9]);
        // sttFinalMs should be empty string
        assertEquals("", fields[29]);
        // llmTimeToFirstTokenMs should be empty string
        assertEquals("", fields[35]);
        // totalTurnMs should be formatted double
        assertEquals("150.00", fields[49]);
        // turnSuccess
        assertEquals("false", fields[59]);
        assertEquals("CANCELLED", fields[60]);
    }

    @Test
    @DisplayName("CSV escaping handles quotes, commas, and newlines safely")
    void testCsvEscaping() {
        assertEquals("\"Hello, World\"", VoiceMetricsRecord.escapeCsv("Hello, World"));
        assertEquals("\"Line1\nLine2\"", VoiceMetricsRecord.escapeCsv("Line1\nLine2"));
        assertEquals("\"He said \"\"Hi\"\"\"", VoiceMetricsRecord.escapeCsv("He said \"Hi\""));
        assertEquals("NormalText", VoiceMetricsRecord.escapeCsv("NormalText"));
        assertEquals("", VoiceMetricsRecord.escapeCsv(null));
    }
}
