package com.voiceai.contact.domain.realtime.metrics;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Service responsible for thread-safe, non-blocking, append-only CSV logging
 * of per-turn Voice AI latency metrics to logs/voice-metrics.csv.
 */
@Service
public class VoiceMetricsService {

    private static final Logger log = LoggerFactory.getLogger(VoiceMetricsService.class);

    private static final int QUEUE_CAPACITY = 5000;

    @Value("${metrics.csv.path:logs/voice-metrics.csv}")
    private String csvPath = "logs/voice-metrics.csv";

    @Value("${metrics.architecture.version:v2-streaming}")
    private String architectureVersion = "v2-streaming";

    @Value("${metrics.schema.version:1.0.0}")
    private String schemaVersion = "1.0.0";

    @Value("${metrics.system.prompt.version:1.0}")
    private String systemPromptVersion = "1.0";

    @Value("${metrics.log.sanitized.transcripts:false}")
    private boolean logSanitizedTranscripts = false;

    private final String runId = "run-" + UUID.randomUUID().toString().substring(0, 8) + "-" + System.currentTimeMillis();

    private final BlockingQueue<VoiceMetricsRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean headerWritten = new AtomicBoolean(false);
    private final ReentrantLock fileLock = new ReentrantLock();

    private Thread writerThread;

    public VoiceMetricsService() {
    }

    public VoiceMetricsService(String csvPath, String architectureVersion) {
        this.csvPath = csvPath != null ? csvPath : "logs/voice-metrics.csv";
        this.architectureVersion = architectureVersion != null ? architectureVersion : "v2-streaming";
        this.schemaVersion = "1.0.0";
        this.systemPromptVersion = "1.0";
        this.logSanitizedTranscripts = false;
        init();
    }

    @PostConstruct
    public synchronized void init() {
        if (running.compareAndSet(false, true)) {
            ensureHeaderWritten();
            writerThread = new Thread(this::processQueue, "VoiceMetrics-CsvWriter");
            writerThread.setDaemon(true);
            writerThread.start();
            log.info("[VoiceMetrics] Initialized CSV writer target={} runId={} arch={}",
                    csvPath, runId, architectureVersion);
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        if (running.compareAndSet(true, false)) {
            log.info("[VoiceMetrics] Orderly shutdown initiated. Flushing queue (size={})...", queue.size());
            if (writerThread != null) {
                writerThread.interrupt();
                try {
                    writerThread.join(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            flushSync();
            log.info("[VoiceMetrics] CSV writer shutdown complete.");
        }
    }

    public VoiceTurnMetricsCollector createTurnCollector(
            String sessionId,
            String turnId,
            String agentId,
            String testCaseId) {
        return new VoiceTurnMetricsCollector(
                schemaVersion,
                runId,
                testCaseId != null ? testCaseId : "",
                architectureVersion,
                sessionId,
                turnId,
                agentId,
                systemPromptVersion
        );
    }

    /**
     * Non-blocking write: enqueues record for background CSV append.
     * Drops with a warning if the bounded buffer is full, preserving audio throughput.
     */
    public void recordTurn(VoiceMetricsRecord record) {
        if (record == null) return;
        if (!running.get()) {
            // Service not running (e.g. testing or shutdown), write synchronously
            writeRecordDirect(record);
            return;
        }

        boolean queued = queue.offer(record);
        if (!queued) {
            log.warn("[VoiceMetrics] Buffer full (capacity={}), dropping record for session={} turn={}",
                    QUEUE_CAPACITY, record.sessionId(), record.turnId());
        }
    }

    public boolean isLogSanitizedTranscripts() {
        return logSanitizedTranscripts;
    }

    public String getRunId() {
        return runId;
    }

    public String getArchitectureVersion() {
        return architectureVersion;
    }

    public String getCsvPath() {
        return csvPath;
    }

    private void processQueue() {
        while (running.get() || !queue.isEmpty()) {
            try {
                VoiceMetricsRecord record = queue.poll(500, TimeUnit.MILLISECONDS);
                if (record != null) {
                    writeRecordDirect(record);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.error("[VoiceMetrics] Unexpected error processing record queue", e);
            }
        }
        // Drain any remaining items after stop
        VoiceMetricsRecord record;
        while ((record = queue.poll()) != null) {
            writeRecordDirect(record);
        }
    }

    public void flushSync() {
        VoiceMetricsRecord record;
        while ((record = queue.poll()) != null) {
            writeRecordDirect(record);
        }
    }

    private void ensureHeaderWritten() {
        if (csvPath == null || csvPath.isBlank()) {
            csvPath = "logs/voice-metrics.csv";
        }
        fileLock.lock();
        try {
            File file = new File(csvPath);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }

            if (!file.exists() || file.length() == 0) {
                try (BufferedWriter writer = new BufferedWriter(new FileWriter(file, true))) {
                    writer.write(VoiceMetricsRecord.CSV_HEADER);
                    writer.newLine();
                    writer.flush();
                    headerWritten.set(true);
                    log.info("[VoiceMetrics] Wrote CSV header to {}", csvPath);
                } catch (IOException e) {
                    log.error("[VoiceMetrics] Failed to write header to CSV: {}", csvPath, e);
                }
            } else {
                headerWritten.set(true);
            }
        } catch (Exception e) {
            log.error("[VoiceMetrics] Unexpected error ensuring header in CSV: {}", csvPath, e);
        } finally {
            fileLock.unlock();
        }
    }

    private void writeRecordDirect(VoiceMetricsRecord record) {
        if (record == null) {
            return;
        }
        try {
            ensureHeaderWritten();
            if (csvPath == null || csvPath.isBlank()) {
                csvPath = "logs/voice-metrics.csv";
            }
            fileLock.lock();
            try {
                File file = new File(csvPath);
                try (BufferedWriter writer = new BufferedWriter(new FileWriter(file, true))) {
                    writer.write(record.toCsvRow());
                    writer.newLine();
                    writer.flush();
                } catch (IOException e) {
                    log.error("[VoiceMetrics] Failed to append record to CSV: {}", csvPath, e);
                }
            } finally {
                fileLock.unlock();
            }
        } catch (Exception e) {
            log.error("[VoiceMetrics] Unexpected error writing record to CSV: {}", csvPath, e);
        }
    }
}
