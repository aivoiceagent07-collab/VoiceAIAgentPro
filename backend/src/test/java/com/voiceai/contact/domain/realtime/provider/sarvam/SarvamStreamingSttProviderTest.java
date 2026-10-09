package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider.SttListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

public class SarvamStreamingSttProviderTest {

    private SarvamStreamingSttProvider provider;
    private WebSocket mockWebSocket;
    private SttListener mockListener;

    @BeforeEach
    void setUp() throws Exception {
        provider = new SarvamStreamingSttProvider("fake-key", new ObjectMapper());
        mockWebSocket = mock(WebSocket.class);
        mockListener = mock(SttListener.class);
        provider.setListener(mockListener);

        // Inject the mock websocket using reflection since it's private and set via builder in startStream
        java.lang.reflect.Field field = SarvamStreamingSttProvider.class.getDeclaredField("webSocket");
        field.setAccessible(true);
        field.set(provider, mockWebSocket);
    }

    @Test
    void testSuccessfulSend_ReleasesCapacity() {
        CompletableFuture<WebSocket> future = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(future);

        byte[] pcmData = new byte[100];
        provider.onAudioFrame(pcmData);

        // Capacity is occupied
        verify(mockWebSocket, times(1)).sendText(any(), anyBoolean());
        verify(mockListener, never()).onError(any());

        future.complete(mockWebSocket);

        // Async completion successful, no error
        verify(mockListener, never()).onError(any());
        
        // Ensure we can send 50 more without error
        for (int i = 0; i < 50; i++) {
            CompletableFuture<WebSocket> f = new CompletableFuture<>();
            when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(f);
            provider.onAudioFrame(pcmData);
            f.complete(mockWebSocket);
        }
        verify(mockListener, never()).onError(any());
    }

    @Test
    void testExceptionalSendCompletion_NotifiesListener() {
        CompletableFuture<WebSocket> future = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(future);

        provider.onAudioFrame(new byte[100]);
        verify(mockWebSocket, times(1)).sendText(any(), anyBoolean());

        RuntimeException exception = new RuntimeException("Network error");
        future.completeExceptionally(exception);

        verify(mockListener, times(1)).onError(exception);
    }

    @Test
    void testSynchronousSendException_NotifiesListenerAndReleasesCapacity() {
        RuntimeException syncException = new RuntimeException("Socket closed");
        when(mockWebSocket.sendText(any(), anyBoolean())).thenThrow(syncException);

        provider.onAudioFrame(new byte[100]);

        verify(mockListener, times(1)).onError(syncException);

        // Ensure capacity was released
        for (int i = 0; i < 50; i++) {
            doReturn(CompletableFuture.completedFuture(mockWebSocket)).when(mockWebSocket).sendText(any(), anyBoolean());
            provider.onAudioFrame(new byte[100]);
        }
        
        // Only the first sync error should be recorded
        verify(mockListener, times(1)).onError(any());
    }

    @Test
    void testBackpressureLimit_RejectsExcessiveSends() {
        CompletableFuture<WebSocket> incompleteFuture = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(incompleteFuture);

        // Fill up to max (50)
        for (int i = 0; i < 50; i++) {
            provider.onAudioFrame(new byte[100]);
        }
        verify(mockListener, never()).onError(any());

        // 51st send should exceed limit and call onError
        provider.onAudioFrame(new byte[100]);
        
        verify(mockListener, times(1)).onError(argThat(ex -> 
            ex instanceof IllegalStateException && 
            ex.getMessage().contains("limit exceeded: 50")
        ));
    }

    @Test
    void testByteBackpressureLimit_RejectsExcessiveBytes() {
        CompletableFuture<WebSocket> incompleteFuture = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(incompleteFuture);

        // A single huge payload that will exceed 512,000 bytes when serialized
        // PCM 400,000 bytes -> Base64 533,336 bytes + JSON overhead > 512,000 limit
        byte[] hugePayload = new byte[400000];
        
        provider.onAudioFrame(hugePayload);
        
        verify(mockListener, times(1)).onError(argThat(ex -> 
            ex instanceof IllegalStateException && 
            ex.getMessage().contains("byte backpressure limit exceeded: 512000")
        ));
        
        // Ensure webSocket.sendText was never called for this huge payload
        verify(mockWebSocket, never()).sendText(any(), anyBoolean());
    }

    @Test
    void testConcurrentProducers() throws Exception {
        CompletableFuture<WebSocket> incompleteFuture = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(incompleteFuture);

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(10);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        
        for (int i = 0; i < 100; i++) {
            executor.submit(() -> {
                try {
                    latch.await();
                    provider.onAudioFrame(new byte[100]);
                } catch (Exception e) {
                    // Ignore
                }
            });
        }
        
        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS);
        
        // Exact 50 should be successful, and the rest rejected
        verify(mockWebSocket, times(50)).sendText(any(), anyBoolean());
        
        // There should be exactly 50 limit exceeded errors
        verify(mockListener, times(50)).onError(argThat(ex -> 
            ex instanceof IllegalStateException && 
            ex.getMessage().contains("limit exceeded: 50")
        ));
    }

    @Test
    void testOldProviderCompletionsDoNotAffectNewProvider() throws Exception {
        SarvamStreamingSttProvider oldProvider = new SarvamStreamingSttProvider("fake-key", new ObjectMapper());
        WebSocket oldMockSocket = mock(WebSocket.class);
        SttListener oldListener = mock(SttListener.class);
        oldProvider.setListener(oldListener);
        java.lang.reflect.Field field = SarvamStreamingSttProvider.class.getDeclaredField("webSocket");
        field.setAccessible(true);
        field.set(oldProvider, oldMockSocket);

        CompletableFuture<WebSocket> oldFuture = new CompletableFuture<>();
        when(oldMockSocket.sendText(any(), anyBoolean())).thenReturn(oldFuture);
        
        // Fill up old provider
        for (int i = 0; i < 50; i++) {
            oldProvider.onAudioFrame(new byte[100]);
        }

        // Fill up new provider
        CompletableFuture<WebSocket> newFuture = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(newFuture);
        for (int i = 0; i < 50; i++) {
            provider.onAudioFrame(new byte[100]);
        }

        // Both are full, next will fail
        oldProvider.onAudioFrame(new byte[100]);
        provider.onAudioFrame(new byte[100]);
        verify(oldListener, times(1)).onError(any());
        verify(mockListener, times(1)).onError(any());

        // Complete old future, should only release old provider's capacity
        oldFuture.complete(oldMockSocket);
        
        // Old provider can now accept
        oldProvider.onAudioFrame(new byte[100]);
        verify(oldListener, times(1)).onError(any()); // Still just 1 error

        // New provider is STILL full
        provider.onAudioFrame(new byte[100]);
        verify(mockListener, times(2)).onError(any()); // Fails again
    }

    @Test
    void testCancellationDoesNotLeakCapacity() {
        CompletableFuture<WebSocket> future = new CompletableFuture<>();
        when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(future);

        provider.onAudioFrame(new byte[100]);
        
        // Simulate cancellation/close
        provider.stopStream();
        verify(mockWebSocket, times(1)).sendClose(eq(WebSocket.NORMAL_CLOSURE), anyString());

        // Exceptionally complete the cancelled future
        future.completeExceptionally(new RuntimeException("Socket closed during cancellation"));

        // Capacity should be released, and we should be able to send 50 more without error
        for (int i = 0; i < 50; i++) {
            when(mockWebSocket.sendText(any(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(mockWebSocket));
            provider.onAudioFrame(new byte[100]);
        }
        
        verify(mockListener, never()).onError(argThat(ex -> 
            ex instanceof IllegalStateException && 
            ex.getMessage().contains("limit exceeded: 50")
        ));
    }
}
