package com.voiceai.contact.domain.realtime.transport;

import com.voiceai.contact.domain.realtime.runtime.AgentRuntimeConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class RealtimeSessionTest {

    private WebSocketSession webSocketSession;
    private AgentRuntimeConfig agentConfig;
    private RealtimeSession realtimeSession;

    @BeforeEach
    void setup() {
        webSocketSession = mock(WebSocketSession.class);
        when(webSocketSession.isOpen()).thenReturn(true);
        agentConfig = mock(AgentRuntimeConfig.class);
        realtimeSession = new RealtimeSession(webSocketSession, "agent1", agentConfig);
    }

    @Test
    void testQueueCapacityOverflow() {
        // 1. Enqueue a blocker chunk to keep the executor busy (e.g. 1 second delay)
        byte[] blocker = new byte[32000];
        assertTrue(realtimeSession.sendAudio(blocker, 1), "Should accept blocker");
        
        // At this point, blocker is polled from queue and executor is sleeping for 1000ms.
        // The queue is now empty and queuedBytes = 0.
        
        // 2. Enqueue 160,000 bytes (limit). It will stay in the queue.
        byte[] fullCapacity = new byte[160000];
        assertTrue(realtimeSession.sendAudio(fullCapacity, 1), "Should accept full capacity");
        
        // 3. Next chunk should overflow, but now we have backpressure!
        // It will block until the blocker chunk finishes (1s) and then queue clears up.
        // So it should eventually return true!
        byte[] overflow = new byte[1];
        long start = System.currentTimeMillis();
        assertTrue(realtimeSession.sendAudio(overflow, 1), "Should wait and eventually accept audio when queue drains");
        assertTrue(System.currentTimeMillis() - start >= 500, "Should have blocked waiting for queue space");
    }
    
    @Test
    void testConcurrentProducers() throws InterruptedException {
        int numThreads = 10;
        int chunksPerThread = 5;
        byte[] chunk = new byte[1000]; // Total 50000 bytes
        
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(numThreads);
        AtomicInteger acceptedCount = new AtomicInteger(0);
        
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        
        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < chunksPerThread; j++) {
                        if (realtimeSession.sendAudio(chunk, 1)) {
                            acceptedCount.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }
        
        startLatch.countDown();
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));
        
        assertEquals(50, acceptedCount.get(), "All chunks should be accepted concurrently");
    }

    @Test
    void testQueueClearing() {
        byte[] chunk = new byte[32000];
        realtimeSession.sendAudio(chunk, 1);
        realtimeSession.sendAudio(chunk, 1);
        
        realtimeSession.clearAudioQueue(1);
        
        // Next chunk should be accepted because queue is cleared
        byte[] hugeChunk = new byte[160000];
        assertTrue(realtimeSession.sendAudio(hugeChunk, 2), "Queue should be empty and accept full capacity");
    }

    @Test
    void testOverflowIsolation() throws InterruptedException {
        // Blocker to suspend queue processing
        byte[] blocker = new byte[32000];
        assertTrue(realtimeSession.sendAudio(blocker, 1));
        
        // Fill up to max capacity
        byte[] fullCapacity = new byte[160000];
        assertTrue(realtimeSession.sendAudio(fullCapacity, 1));
        
        // Overflow will block. We need another thread to clear the queue!
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean overflowAccepted = new AtomicBoolean(false);
        new Thread(() -> {
            boolean result = realtimeSession.sendAudio(blocker, 1);
            overflowAccepted.set(result);
            latch.countDown();
        }).start();
        
        // Wait briefly to ensure it is blocked
        Thread.sleep(100);
        
        // Barge-in occurs during generation 1
        realtimeSession.clearAudioQueue(1);
        
        assertTrue(latch.await(2, TimeUnit.SECONDS));
        
        // Wait, the blocked thread was generation 1. When clearAudioQueue(1) happened, 
        // minValidGeneration became 2. So the blocked sendAudio(..., 1) should return FALSE immediately!
        assertFalse(overflowAccepted.get(), "Old generation dropped after barge-in while blocking");
        
        // New generation (2) should work perfectly
        assertTrue(realtimeSession.sendAudio(blocker, 2), "New generation accepted");
    }
    
    @Test
    void testSessionClosure() {
        realtimeSession.closeSession();
        byte[] chunk = new byte[32000];
        assertFalse(realtimeSession.sendAudio(chunk, 1), "Should reject audio after closure");
    }

    @Test
    void testSendFailureClosesSession() throws Exception {
        doThrow(new RuntimeException("Socket dead")).when(webSocketSession).sendMessage(any());
        
        byte[] chunk = new byte[1000];
        realtimeSession.sendAudio(chunk, 1);
        
        // Let audioExecutor process it
        Thread.sleep(200);
        
        // Session should be closed, next send rejected
        assertFalse(realtimeSession.sendAudio(chunk, 1), "Session should be closed after send error");
        verify(webSocketSession).close(any());
    }

    @Test
    void testDrainFailureDuringClosure() throws Exception {
        // Mock a failure during send
        doThrow(new RuntimeException("Connection lost")).when(webSocketSession).sendMessage(any());
        
        byte[] chunk = new byte[1000];
        realtimeSession.sendAudio(chunk, 1);
        
        java.util.concurrent.CompletableFuture<Void> drainFuture = realtimeSession.awaitAudioQueueDrained();
        
        Thread.sleep(200); // Allow executor to attempt send and fail
        
        assertTrue(drainFuture.isCompletedExceptionally(), "Drain future should complete exceptionally on failure");
    }

    @Test
    void testAudioPacingDriftCorrection() throws Exception {
        java.util.concurrent.ScheduledExecutorService mockExecutor = mock(java.util.concurrent.ScheduledExecutorService.class);
        
        java.lang.reflect.Field executorField = RealtimeSession.class.getDeclaredField("audioExecutor");
        executorField.setAccessible(true);
        
        // Ensure old executor is shut down
        java.util.concurrent.ScheduledExecutorService oldExec = (java.util.concurrent.ScheduledExecutorService) executorField.get(realtimeSession);
        oldExec.shutdownNow();
        
        executorField.set(realtimeSession, mockExecutor);

        org.mockito.ArgumentCaptor<Runnable> taskCaptor = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        org.mockito.ArgumentCaptor<Long> delayCaptor = org.mockito.ArgumentCaptor.forClass(Long.class);
        
        // 1. Send first frame of 3200 bytes (100ms)
        realtimeSession.sendAudio(new byte[3200], 1);
        
        // Verify it was sent immediately inline because queue was empty and isSendingAudio transitioned false -> true
        verify(webSocketSession, times(1)).sendMessage(any());
        
        // Verify schedule was called for the next check
        verify(mockExecutor, times(1)).schedule(taskCaptor.capture(), delayCaptor.capture(), eq(TimeUnit.MILLISECONDS));
        
        // The first delay should be exactly the duration of the frame (100ms) because nextAudioSendTimeMs was 0
        long firstDelay = delayCaptor.getValue();
        assertTrue(firstDelay >= 90 && firstDelay <= 100, "First delay should be exactly 100ms, was " + firstDelay);
        
        // Now simulate that the executor runs the scheduled task 50ms LATE
        // This is done by waiting 150ms before executing the captured task (100ms scheduled + 50ms delay).
        Thread.sleep(150);
        
        // 2. We need a second frame in the queue to trigger the next schedule
        realtimeSession.sendAudio(new byte[3200], 1); // another 100ms
        
        // Run the task that was captured from the first frame
        taskCaptor.getValue().run();
        
        // Verify second send
        verify(webSocketSession, times(2)).sendMessage(any());
        
        // Verify schedule was called again
        verify(mockExecutor, times(2)).schedule(taskCaptor.capture(), delayCaptor.capture(), eq(TimeUnit.MILLISECONDS));
        
        // The SECOND schedule delay should compensate for the 50ms drift!
        // Instead of 100ms, it should be approximately 50ms.
        long secondDelay = delayCaptor.getValue();
        assertTrue(secondDelay <= 75, "Second delay should compensate for drift, was " + secondDelay);
        
        // 3. Clear queue
        realtimeSession.clearAudioQueue(1);
        
        // Run the task again to trigger queue empty state
        taskCaptor.getValue().run();
        
        // Send a new generation frame, nextAudioSendTimeMs should have been reset
        realtimeSession.sendAudio(new byte[3200], 2);
        
        verify(mockExecutor, times(3)).schedule(taskCaptor.capture(), delayCaptor.capture(), eq(TimeUnit.MILLISECONDS));
        
        long thirdDelay = delayCaptor.getValue();
        assertTrue(thirdDelay >= 90 && thirdDelay <= 100, "Third delay should be reset to 100ms, was " + thirdDelay);
    }

    @Test
    void testConcurrentEnqueueVersusClear() throws InterruptedException, NoSuchFieldException, IllegalAccessException {
        int numThreads = 5;
        int chunksPerThread = 100;
        byte[] chunk = new byte[100]; 
        
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(numThreads + 1); 
        
        ExecutorService executor = Executors.newFixedThreadPool(numThreads + 1);
        
        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < chunksPerThread; j++) {
                        realtimeSession.sendAudio(chunk, 1);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }
        
        executor.submit(() -> {
            try {
                startLatch.await();
                for (int j = 0; j < 5; j++) {
                    Thread.sleep(5);
                    realtimeSession.clearAudioQueue(1);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                doneLatch.countDown();
            }
        });
        
        startLatch.countDown();
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));
        
        java.lang.reflect.Field bytesField = RealtimeSession.class.getDeclaredField("queuedBytes");
        bytesField.setAccessible(true);
        java.util.concurrent.atomic.AtomicLong queuedBytes = (java.util.concurrent.atomic.AtomicLong) bytesField.get(realtimeSession);
        
        assertTrue(queuedBytes.get() >= 0, "Queued bytes should never be negative");
    }

    @Test
    void testQueueOverflowVersusConcurrentDequeue() throws Exception {
        CountDownLatch sendLatch = new CountDownLatch(1);
        doAnswer(invocation -> {
            sendLatch.await(1, TimeUnit.SECONDS);
            return null;
        }).when(webSocketSession).sendMessage(any());
        
        for (int i = 0; i < 17; i++) {
            assertTrue(realtimeSession.sendAudio(new byte[10000], 1));
        }
        
        byte[] chunk = new byte[10000];
        
        // This will block because we've sent 170,000 bytes (limit 160,000)
        AtomicBoolean sendResult = new AtomicBoolean(false);
        CountDownLatch resultLatch = new CountDownLatch(1);
        new Thread(() -> {
            sendResult.set(realtimeSession.sendAudio(chunk, 1));
            resultLatch.countDown();
        }).start();
        
        // Ensure the thread is blocked
        assertFalse(resultLatch.await(200, TimeUnit.MILLISECONDS), "Should block waiting for space");
        
        // Release the latch so the first chunk finishes sending
        sendLatch.countDown();
        
        // Now it should unblock and return true
        assertTrue(resultLatch.await(5, TimeUnit.SECONDS), "Should complete after space is available");
        assertTrue(sendResult.get(), "Should return true after blocking for space");
    }
}
