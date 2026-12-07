package com.voiceai.contact.domain.realtime.transport;

import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import com.voiceai.contact.domain.realtime.runtime.RealtimeAudioOutput;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class RealtimeSession implements RealtimeAudioOutput {
    private static final Logger log = LoggerFactory.getLogger(RealtimeSession.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private final WebSocketSession webSocketSession;
    private final String sessionId;
    private final String agentId;
    private final AgentRuntimeConfig agentConfig;
    private final Instant createdAt;
    private Instant lastActivityAt;
    private boolean initialized;
    private com.voiceai.contact.domain.realtime.runtime.AgentRuntime agentRuntime;
    private final AtomicBoolean isClosing = new AtomicBoolean(false);
    
    private long sentFrames;
    private long receivedFrames;
    private long sentBytes;
    private long receivedBytes;

    public RealtimeSession(WebSocketSession webSocketSession, String agentId, AgentRuntimeConfig agentConfig) {
        this.webSocketSession = webSocketSession;
        this.sessionId = webSocketSession.getId();
        this.agentId = agentId;
        this.agentConfig = agentConfig;
        this.createdAt = Instant.now();
        this.lastActivityAt = this.createdAt;
        this.initialized = true;
        this.sentFrames = 0;
        this.receivedFrames = 0;
        this.sentBytes = 0;
        this.receivedBytes = 0;
        log.info("[TTS_AUDIO_QUEUE] STARTED sessionId={}", sessionId);
    }

    private static class AudioFrame {
        final byte[] data;
        final int generation;
        AudioFrame(byte[] data, int generation) {
            this.data = data;
            this.generation = generation;
        }
    }

    private final ConcurrentLinkedQueue<AudioFrame> audioQueue = new ConcurrentLinkedQueue<>();
    private final ScheduledExecutorService audioExecutor = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean isSendingAudio = new AtomicBoolean(false);
    
    private final AtomicLong queuedBytes = new AtomicLong(0);
    private final AtomicInteger minValidGeneration = new AtomicInteger(0);
    private static final long MAX_QUEUED_BYTES = 160000; // 5 seconds of 16kHz PCM16
    private final ReentrantLock sendLock = new ReentrantLock();
    private volatile long currentSendStartTime = 0;
    private long nextAudioSendTimeNanos = 0;

    @Override
    public boolean sendAudio(byte[] audioData, int turnGeneration) {
        if (isClosing.get() || !webSocketSession.isOpen()) {
            log.info("[Pipeline] AUDIO_OUT_DROPPED sessionId={} reason=SESSION_CLOSED audioBytes={}", getSessionId(), audioData.length);
            return false;
        }
        
        if (turnGeneration < minValidGeneration.get()) {
            log.info("[Pipeline] AUDIO_OUT_DROPPED sessionId={} reason=STALE_GENERATION generation={}", getSessionId(), turnGeneration);
            return false;
        }
        
        long newBytes = queuedBytes.addAndGet(audioData.length);
        if (newBytes > MAX_QUEUED_BYTES) {
            queuedBytes.addAndGet(-audioData.length);
            
            long waitStart = System.currentTimeMillis();
            while (queuedBytes.get() > 0 && queuedBytes.get() + audioData.length > MAX_QUEUED_BYTES) {
                if (isClosing.get() || !webSocketSession.isOpen()) {
                    return false;
                }
                if (turnGeneration < minValidGeneration.get()) {
                    return false;
                }
                long sendStart = currentSendStartTime;
                if (sendStart > 0 && System.currentTimeMillis() - sendStart > 5000) {
                    log.error("[Pipeline] AUDIO_SEND_STALL_DETECTED sessionId={}", getSessionId());
                    closeSession();
                    return false;
                }
                if (System.currentTimeMillis() - waitStart > 10000) {
                    log.error("[Pipeline] AUDIO_QUEUE_DRAIN_TIMEOUT sessionId={}", getSessionId());
                    closeSession();
                    return false;
                }
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            
            if (isClosing.get() || !webSocketSession.isOpen()) {
                return false;
            }
            if (turnGeneration < minValidGeneration.get()) {
                return false;
            }
            
            queuedBytes.addAndGet(audioData.length);
        }
        
        audioQueue.offer(new AudioFrame(audioData, turnGeneration));
        scheduleNextAudioChunk();
        return true;
    }

    private void scheduleNextAudioChunk() {
        if (isClosing.get() || !webSocketSession.isOpen()) return;
        
        if (isSendingAudio.compareAndSet(false, true)) {
            sendNextAudioChunk();
        }
    }

    private volatile java.util.concurrent.CompletableFuture<Void> audioQueueDrainedFuture;

    @Override
    public java.util.concurrent.CompletableFuture<Void> awaitAudioQueueDrained() {
        if (isClosing.get()) {
            java.util.concurrent.CompletableFuture<Void> future = new java.util.concurrent.CompletableFuture<>();
            future.completeExceptionally(new RuntimeException("Session already closed"));
            return future;
        }
        if (audioQueue.isEmpty() && !isSendingAudio.get()) {
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        java.util.concurrent.CompletableFuture<Void> future = new java.util.concurrent.CompletableFuture<>();
        this.audioQueueDrainedFuture = future;
        if (audioQueue.isEmpty() && !isSendingAudio.get()) {
            this.audioQueueDrainedFuture = null;
            future.complete(null);
        }
        return future;
    }

    private void sendNextAudioChunk() {
        AudioFrame frame = audioQueue.poll();
        if (frame == null) {
            nextAudioSendTimeNanos = 0; // reset pacing
            isSendingAudio.set(false);
            if (!audioQueue.isEmpty() && isSendingAudio.compareAndSet(false, true)) {
                sendNextAudioChunk();
            } else {
                java.util.concurrent.CompletableFuture<Void> future = audioQueueDrainedFuture;
                if (future != null) {
                    audioQueueDrainedFuture = null;
                    future.complete(null);
                }
            }
            return;
        }
        
        long remaining = queuedBytes.addAndGet(-frame.data.length);
        if (remaining < 0) queuedBytes.set(0);
        
        if (frame.generation < minValidGeneration.get()) {
            // Stale frame, skip and try next
            sendNextAudioChunk();
            return;
        }
        
        if (isClosing.get() || !webSocketSession.isOpen()) {
            isSendingAudio.set(false);
            java.util.concurrent.CompletableFuture<Void> future = audioQueueDrainedFuture;
            if (future != null) {
                audioQueueDrainedFuture = null;
                future.complete(null);
            }
            return;
        }
        currentSendStartTime = System.currentTimeMillis();
        boolean success = false;
        try {
            if (sendLock.tryLock(2, TimeUnit.SECONDS)) {
                try {
                    webSocketSession.sendMessage(new BinaryMessage(frame.data));
                } finally {
                    sendLock.unlock();
                }
                incrementSentFrames(frame.data.length);
                success = true;
            } else {
                log.error("[Pipeline] AUDIO_OUT_TIMEOUT sessionId={}", getSessionId());
            }
        } catch (InterruptedException e) {
            log.warn("[Pipeline] AUDIO_OUT_INTERRUPTED sessionId={}", getSessionId());
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("[Pipeline] AUDIO_OUT_ERROR sessionId={} error={}", getSessionId(), e.getMessage());
        } finally {
            currentSendStartTime = 0;
        }

        if (!success) {
            nextAudioSendTimeNanos = 0;
            closeSession();
            return;
        }

        long durationNanos = ((frame.data.length * 1000L) / 32000L) * 1_000_000L;
        long now = System.nanoTime();
        
        if (nextAudioSendTimeNanos == 0 || now > nextAudioSendTimeNanos + 1_000_000_000L) {
            // Start of new sequence, or we fell so far behind (>1s) that we must reset
            nextAudioSendTimeNanos = now + durationNanos;
        } else {
            nextAudioSendTimeNanos += durationNanos;
        }
        
        long delayMs = Math.max(0, (nextAudioSendTimeNanos - System.nanoTime()) / 1_000_000L);
        audioExecutor.schedule(this::sendNextAudioChunk, delayMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public void clearAudioQueue(int upToGeneration) {
        int newMinValid = upToGeneration + 1;
        int current = minValidGeneration.get();
        while (newMinValid > current && !minValidGeneration.compareAndSet(current, newMinValid)) {
            current = minValidGeneration.get();
        }
        
        int clearedFrames = 0;
        long clearedBytes = 0;
        
        while (true) {
            AudioFrame head = audioQueue.peek();
            if (head != null && head.generation <= upToGeneration) {
                AudioFrame polled = audioQueue.poll();
                if (polled != null) {
                    long remaining = queuedBytes.addAndGet(-polled.data.length);
                    if (remaining < 0) queuedBytes.set(0);
                    clearedFrames++;
                    clearedBytes += polled.data.length;
                }
            } else {
                break;
            }
        }
        
        // When invalidating generations (like barge-in), we reset the pacing 
        // to immediately process the next generation's audio.
        nextAudioSendTimeNanos = 0;
        
        log.info("[TTS_AUDIO_QUEUE] CLEARED sessionId={} upToGeneration={} clearedFrames={} clearedBytes={}", 
                 sessionId, upToGeneration, clearedFrames, clearedBytes);
    }

    @Override
    public void sendError(String code, String message) {
        sendError(code, message, null, false);
    }

    @Override
    public void sendError(String code, String message, String category, boolean recoverable) {
        if (!isClosing.get() && webSocketSession.isOpen()) {
            try {
                ObjectNode errorNode = objectMapper.createObjectNode();
                errorNode.put("event", "error");
                errorNode.put("code", code);
                errorNode.put("message", message);
                if (category != null) {
                    errorNode.put("category", category);
                    errorNode.put("recoverable", recoverable);
                }
                
                if (sendLock.tryLock(2, TimeUnit.SECONDS)) {
                    try {
                        webSocketSession.sendMessage(new TextMessage(errorNode.toString()));
                    } finally {
                        sendLock.unlock();
                    }
                } else {
                    log.error("[Pipeline] ERROR_OUT_TIMEOUT sessionId={}", getSessionId());
                    closeSession();
                }
            } catch (InterruptedException e) {
                log.warn("[Pipeline] ERROR_OUT_INTERRUPTED sessionId={}", getSessionId());
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("[Pipeline] ERROR_OUT_ERROR sessionId={} error={}", getSessionId(), e.getMessage());
                closeSession();
            }
        }
    }

    @Override
    public void sendControlMessage(String json) {
        if (!isClosing.get() && webSocketSession.isOpen()) {
            log.info("[CONTROL_TRACE] SEND_START sessionId={} event={} thread={}", getSessionId(), json, Thread.currentThread().getName());
            try {
                if (sendLock.tryLock(2, TimeUnit.SECONDS)) {
                    try {
                        webSocketSession.sendMessage(new TextMessage(json));
                    } finally {
                        sendLock.unlock();
                    }
                    log.info("[CONTROL_TRACE] SEND_SUCCESS sessionId={} event={}", getSessionId(), json);
                } else {
                    log.error("[CONTROL_TRACE] SEND_TIMEOUT sessionId={} event={}", getSessionId(), json);
                    closeSession();
                }
            } catch (InterruptedException e) {
                log.warn("[CONTROL_TRACE] SEND_INTERRUPTED sessionId={} event={}", getSessionId(), json);
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("[CONTROL_TRACE] SEND_ERROR sessionId={} event={} error={}", getSessionId(), json, e.getMessage(), e);
                closeSession();
            }
        } else {
            log.info("[CONTROL_TRACE] SEND_SKIPPED sessionId={} event={} isOpen={} isClosing={}", getSessionId(), json, webSocketSession.isOpen(), isClosing.get());
        }
    }

    @Override
    public void closeSession() {
        if (isClosing.compareAndSet(false, true)) {
            log.info("[Pipeline] SESSION_CLOSE_INITIATED sessionId={}", getSessionId());
            try {
                // Close the WebSocket first so it sends a clean 1000 CloseStatus
                // before we start interrupting threads which might be doing a blocking send
                if (webSocketSession.isOpen()) {
                    log.error("[INSTRUMENT_WS] Backend RealtimeSession closing WebSocket code=1000", new Exception("Stack Trace"));
                    webSocketSession.close(org.springframework.web.socket.CloseStatus.NORMAL);
                }

                java.util.concurrent.CompletableFuture<Void> drainFuture = audioQueueDrainedFuture;
                if (drainFuture != null) {
                    audioQueueDrainedFuture = null;
                    drainFuture.completeExceptionally(new RuntimeException("Session closed before audio drained"));
                }

                audioExecutor.shutdownNow();
                log.info("[TTS_AUDIO_QUEUE] STOPPED sessionId={}", sessionId);
                if (agentRuntime != null) {
                    agentRuntime.interrupt();
                }
            } catch (Exception e) {
                log.error("[Pipeline] SESSION_CLOSE_ERROR sessionId={} error={}", getSessionId(), e.getMessage());
            }
        } else {
            log.debug("[Pipeline] SESSION_ALREADY_CLOSING sessionId={}", getSessionId());
        }
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getAgentId() {
        return agentId;
    }

    public AgentRuntimeConfig getAgentConfig() {
        return agentConfig;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastActivityAt() {
        return lastActivityAt;
    }

    public void updateLastActivity() {
        this.lastActivityAt = Instant.now();
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void setInitialized(boolean initialized) {
        this.initialized = initialized;
    }

    public com.voiceai.contact.domain.realtime.runtime.AgentRuntime getAgentRuntime() {
        return agentRuntime;
    }

    public void setAgentRuntime(com.voiceai.contact.domain.realtime.runtime.AgentRuntime agentRuntime) {
        this.agentRuntime = agentRuntime;
    }

    public void incrementReceivedFrames(long bytes) {
        this.receivedFrames++;
        this.receivedBytes += bytes;
        updateLastActivity();
    }

    public void incrementSentFrames(long bytes) {
        this.sentFrames++;
        this.sentBytes += bytes;
        updateLastActivity();
    }

    public long getSentFrames() { return sentFrames; }
    public long getReceivedFrames() { return receivedFrames; }
    public long getSentBytes() { return sentBytes; }
    public long getReceivedBytes() { return receivedBytes; }

    private final AtomicInteger forwardedChunks = new AtomicInteger(0);
    private final AtomicLong forwardedBytes = new AtomicLong(0);
    private final AtomicReference<Instant> lastForwardedAt = new AtomicReference<>(null);

    public void recordAudioForwarded(int bytes) {
        int chunks = forwardedChunks.incrementAndGet();
        long totalBytes = forwardedBytes.addAndGet(bytes);
        Instant now = Instant.now();
        lastForwardedAt.set(now);
        
        if (chunks % 100 == 0) {
            String timestamp = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneId.systemDefault())
                .format(now);
            log.info("[AudioForwarding] wsSessionId={} agentId={} chunks={} totalBytes={} lastAudioAt={}", 
                     sessionId, agentId, chunks, totalBytes, timestamp);
        }
    }

    public void logFinalForwardingSummary() {
        String timestamp = lastForwardedAt.get() != null ? 
            DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneId.systemDefault())
                .format(lastForwardedAt.get()) : "never";
        
        log.info("[AudioForwarding] Session summary: wsSessionId={} agentId={} chunks={} totalBytes={} lastAudioAt={}",
                 sessionId, agentId, forwardedChunks.get(), forwardedBytes.get(), timestamp);
    }
}
