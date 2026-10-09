package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.http.WebSocket;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SarvamStreamingTtsProviderLifecycleTest {

    private ObjectMapper objectMapper = new ObjectMapper();
    private SarvamStreamingTtsProvider provider;
    private StreamingTtsProvider.TtsListener mockListener;
    private TtsConfig config;

    @BeforeEach
    void setUp() {
        provider = new SarvamStreamingTtsProvider("fake-key", objectMapper);
        mockListener = mock(StreamingTtsProvider.TtsListener.class);
        provider.setListener(mockListener);
        config = new TtsConfig("test-voice", "test-model", "hi-IN");
    }

    private TtsState getState() throws Exception {
        Field stateField = SarvamStreamingTtsProvider.class.getDeclaredField("state");
        stateField.setAccessible(true);
        AtomicReference<Object> ref = (AtomicReference<Object>) stateField.get(provider);
        return (TtsState) ref.get();
    }
    
    private void setState(TtsState state) throws Exception {
        Field stateField = SarvamStreamingTtsProvider.class.getDeclaredField("state");
        stateField.setAccessible(true);
        AtomicReference<Object> ref = (AtomicReference<Object>) stateField.get(provider);
        ref.set(state);
    }
    
    private WebSocket getWebSocket() throws Exception {
        Field wsField = SarvamStreamingTtsProvider.class.getDeclaredField("webSocket");
        wsField.setAccessible(true);
        return (WebSocket) wsField.get(provider);
    }

    @Test
    void test1_startStreamDoesNotConnect() throws Exception {
        provider.startStream(config);
        assertEquals(TtsState.DISCONNECTED, getState());
        assertNull(getWebSocket());
    }

    @Test
    void test4_cancellationWhileDisconnected() throws Exception {
        provider.startStream(config);
        assertEquals(TtsState.DISCONNECTED, getState());
        
        provider.cancel();
        assertEquals(TtsState.CLOSED, getState());
        
        // now if streamText is called, it shouldn't connect
        provider.streamText("Hello world!");
        assertEquals(TtsState.CLOSED, getState());
        assertNull(getWebSocket());
    }
    
    @Test
    void test5_cancellationWhileConnecting() throws Exception {
        provider.startStream(config);
        setState(TtsState.CONNECTING);
        
        provider.cancel();
        assertEquals(TtsState.CLOSED, getState());
    }
}
