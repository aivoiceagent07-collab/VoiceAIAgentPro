package com.voiceai.contact.domain.realtime.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class VoiceMetricsServiceTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Header is written exactly once even across service restarts")
    void testHeaderWrittenExactlyOnce() throws IOException {
        File csvFile = tempDir.resolve("test-metrics.csv").toFile();

        VoiceMetricsService service1 = new VoiceMetricsService(csvFile.getAbsolutePath(), "v2-streaming");
        VoiceTurnMetricsCollector col1 = service1.createTurnCollector("s-1", "t-1", "agent-1", "TC-01");
        col1.recordUserSpeechStart();
        col1.recordUserSpeechEnd();
        service1.recordTurn(col1.completeSuccess());
        service1.shutdown();

        // Restart service with the same file
        VoiceMetricsService service2 = new VoiceMetricsService(csvFile.getAbsolutePath(), "v2-streaming");
        VoiceTurnMetricsCollector col2 = service2.createTurnCollector("s-2", "t-2", "agent-1", "TC-02");
        col2.recordUserSpeechStart();
        col2.recordUserSpeechEnd();
        service2.recordTurn(col2.completeSuccess());
        service2.shutdown();

        List<String> lines = Files.readAllLines(csvFile.toPath());
        assertEquals(3, lines.size(), "Should have exactly 1 header + 2 data rows");
        assertEquals(VoiceMetricsRecord.CSV_HEADER, lines.get(0));
        assertTrue(lines.get(1).contains("t-1"));
        assertTrue(lines.get(2).contains("t-2"));
    }

    @Test
    @DisplayName("Concurrent writers do not interleave rows and all records are preserved")
    void testConcurrentWritesDoNotInterleave() throws Exception {
        File csvFile = tempDir.resolve("concurrent-metrics.csv").toFile();
        VoiceMetricsService service = new VoiceMetricsService(csvFile.getAbsolutePath(), "v2-streaming");

        int threadCount = 20;
        int turnsPerThread = 10;
        int totalExpected = threadCount * turnsPerThread;

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int t = 0; t < threadCount; t++) {
            final int threadId = t;
            executor.submit(() -> {
                try {
                    for (int i = 0; i < turnsPerThread; i++) {
                        VoiceTurnMetricsCollector col = service.createTurnCollector(
                                "sess-" + threadId, "turn-" + i, "agent-" + threadId, "TC-CONC"
                        );
                        col.recordUserSpeechStart();
                        col.recordUserSpeechEnd();
                        col.recordSttFinal("Text " + i, "en-IN", false);
                        service.recordTurn(col.completeSuccess());
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS));
        executor.shutdown();
        service.shutdown();

        List<String> lines = Files.readAllLines(csvFile.toPath());
        assertEquals(totalExpected + 1, lines.size(), "Expected 1 header line + " + totalExpected + " data rows");
        assertEquals(VoiceMetricsRecord.CSV_HEADER, lines.get(0));

        // Verify each line has 64 columns
        for (int i = 1; i < lines.size(); i++) {
            String[] parts = lines.get(i).split(",", -1);
            assertEquals(64, parts.length, "Row " + i + " must have 64 columns");
        }
    }

    @Test
    @DisplayName("Shutdown cleanly flushes buffered records to disk")
    void testShutdownFlushesRecords() throws IOException {
        File csvFile = tempDir.resolve("shutdown-metrics.csv").toFile();
        VoiceMetricsService service = new VoiceMetricsService(csvFile.getAbsolutePath(), "v2-streaming");

        for (int i = 0; i < 5; i++) {
            VoiceTurnMetricsCollector col = service.createTurnCollector("sess-1", "turn-" + i, "agent-1", "TC-SHUT");
            col.recordUserSpeechStart();
            col.recordUserSpeechEnd();
            service.recordTurn(col.completeSuccess());
        }

        service.shutdown();

        List<String> lines = Files.readAllLines(csvFile.toPath());
        assertEquals(6, lines.size(), "Expected header + 5 rows after shutdown flush");
    }

    @Test
    @DisplayName("Disk write error does not crash pipeline or throw unhandled exceptions")
    void testDiskErrorDoesNotThrow() {
        // Pointing to a directory instead of a file causes IOException on write
        File invalidTarget = tempDir.resolve("invalid-dir").toFile();
        invalidTarget.mkdirs();

        VoiceMetricsService service = new VoiceMetricsService(invalidTarget.getAbsolutePath(), "v2-streaming");
        VoiceTurnMetricsCollector col = service.createTurnCollector("s-1", "t-1", "agent-1", "TC-ERR");
        col.recordUserSpeechStart();
        col.recordUserSpeechEnd();

        assertDoesNotThrow(() -> {
            service.recordTurn(col.completeSuccess());
            service.shutdown();
        }, "Disk error must be caught gracefully without throwing");
    }
}
