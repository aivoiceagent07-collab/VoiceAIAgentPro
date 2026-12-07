
package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SarvamStreamingTtsProviderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SarvamStreamingTtsProvider provider;
    private MockWebSocket mockWebSocket;
    private AtomicReference<Object> providerState;
    private Field pendingTextField;

    @BeforeEach
    void setUp() throws Exception {
        provider = new SarvamStreamingTtsProvider("fake-key", objectMapper);
        mockWebSocket = new MockWebSocket();

        Field wsField = SarvamStreamingTtsProvider.class.getDeclaredField("webSocket");
        wsField.setAccessible(true);
        wsField.set(provider, mockWebSocket);

        Field stateField = SarvamStreamingTtsProvider.class.getDeclaredField("state");
        stateField.setAccessible(true);
        providerState = (AtomicReference<Object>) stateField.get(provider);

        pendingTextField = SarvamStreamingTtsProvider.class.getDeclaredField("pendingText");
        pendingTextField.setAccessible(true);
    }

    private void setState(String stateName) throws Exception {
        Class<?> enumClass = Class.forName("com.voiceai.contact.domain.realtime.provider.sarvam.TtsState");
        Object stateEnum = Enum.valueOf((Class<Enum>) enumClass, stateName);
        providerState.set(stateEnum);
    }

    private String getPendingText() throws Exception {
        StringBuilder sb = (StringBuilder) pendingTextField.get(provider);
        return sb.toString();
    }

    private List<String> getSentTexts() {
        return mockWebSocket.sentTexts;
    }

    @Test
    void testBuffering_ExtractsOnSentenceBoundary() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText(" world");
        provider.streamText(". ");
        
        assertEquals("Hello world. ", mockWebSocket.getSentText(0));
        assertEquals("", getPendingText());
    }

    @Test
    void testWordBoundary_SeparatedWords() throws Exception {
        setState("READY");
        provider.streamText("Hello ");
        provider.streamText("world");
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals("Hello world", getPendingText());
    }

    @Test
    void testWordBoundary_CommaAndSpace() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText(",");
        provider.streamText(" world");
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals("Hello, world", getPendingText());
    }

    @Test
    void testWordBoundary_Newline() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText("\n");
        provider.streamText("world");
        
        assertEquals("Hello\n", mockWebSocket.getSentText(0));
        assertEquals("world", getPendingText());
    }

    @Test
    void testWordBoundary_MultipleBoundaries() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText(" ");
        provider.streamText("world");
        provider.streamText("!");
        provider.streamText(" ");
        
        assertEquals("Hello world!", mockWebSocket.getSentText(0));
        assertEquals(" ", getPendingText());
    }

    @Test
    void testWordBoundary_ConsecutiveSpaces() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText("   ");
        provider.streamText("world");
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals("Hello   world", getPendingText());
    }

    @Test
    void testBuffering_ExtractsOnHindiSentenceBoundary() throws Exception {
        setState("READY");
        provider.streamText("नमस्ते");
        provider.streamText(" दुनिया");
        provider.streamText("।");
        
        assertEquals("नमस्ते दुनिया।", mockWebSocket.getSentText(0));
        assertEquals("", getPendingText());
    }

    @Test
    void testWordBoundary_UnicodeBengali() throws Exception {
        setState("READY");
        provider.streamText("নমস্কার ");
        provider.streamText("world");
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals("নমস্কার world", getPendingText());
    }

    @Test
    void testPunctuationOnlyFlush() throws Exception {
        setState("READY");
        provider.streamText("!");
        provider.flush();
        
        assertEquals(0, mockWebSocket.sentTexts.size()); // "!" is dropped
        assertEquals("{\"type\":\"flush\"}", mockWebSocket.flushCommands.get(0));
        assertEquals("", getPendingText());
    }

    // -----------------------------------------------------------------------
    // BLOCKER #1 regression tests: flush() must NOT drop short valid words
    // -----------------------------------------------------------------------

    @Test
    void testFlush_ShortWord_I_IsSent() throws Exception {
        // "I" contains a speakable character — must NOT be discarded
        setState("READY");
        provider.streamText("I");
        provider.flush();

        assertEquals(1, mockWebSocket.sentTexts.size(), "\"I\" must be sent to TTS, not dropped");
        assertEquals("I ", mockWebSocket.getSentText(0));
    }

    @Test
    void testFlush_ShortWord_No_IsSent() throws Exception {
        // "No" has trim().length()==2 — was incorrectly dropped by old rule; must now be sent
        setState("READY");
        provider.streamText("No");
        provider.flush();

        assertEquals(1, mockWebSocket.sentTexts.size(), "\"No\" must be sent to TTS, not dropped");
        assertEquals("No ", mockWebSocket.getSentText(0));
    }

    @Test
    void testFlush_ShortWord_OK_IsSent() throws Exception {
        // "OK" has trim().length()==2 — was incorrectly dropped by old rule; must now be sent
        setState("READY");
        provider.streamText("OK");
        provider.flush();

        assertEquals(1, mockWebSocket.sentTexts.size(), "\"OK\" must be sent to TTS, not dropped");
        assertEquals("OK ", mockWebSocket.getSentText(0));
    }

    @Test
    void testFlush_WhitespaceOnly_IsDropped() throws Exception {
        // A whitespace-only fragment has no speakable character — must be dropped
        setState("READY");
        provider.streamText("   ");
        provider.flush();

        assertEquals(0, mockWebSocket.sentTexts.size(), "Whitespace-only fragment must be dropped");
        assertEquals(1, mockWebSocket.flushCommands.size()); // flush command still sent
    }

    @Test
    void testFlush_PeriodOnly_IsDropped() throws Exception {
        setState("READY");
        provider.streamText(".");
        provider.flush();

        assertEquals(0, mockWebSocket.sentTexts.size(), "\".\" must be dropped — no speakable character");
    }

    @Test
    void testFlush_QuestionMarkOnly_IsDropped() throws Exception {
        setState("READY");
        provider.streamText("?");
        provider.flush();

        assertEquals(0, mockWebSocket.sentTexts.size(), "\"?\" must be dropped — no speakable character");
    }

    @Test
    void testFlush_NewlineOnly_IsDropped() throws Exception {
        setState("READY");
        provider.streamText("\n");
        provider.flush();

        assertEquals(0, mockWebSocket.sentTexts.size(), "Newline-only fragment must be dropped");
    }
    
    @Test
    void testOriginalProductionFailure() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.streamText("!");
        provider.streamText(" ");
        provider.flush();
        
        assertEquals("Hello!", mockWebSocket.getSentText(0));
        assertEquals(1, mockWebSocket.sentTexts.size()); // NO STANDALONE "!"
        assertEquals("{\"type\":\"flush\"}", mockWebSocket.flushCommands.get(0));
    }

    @Test
    void testState_TransitionToFailed_PreventsFlush() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        
        setState("FAILED");
        provider.flush();
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals(0, mockWebSocket.flushCommands.size());
    }

    @Test
    void testState_Cancel_PreventsStreamText() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        
        provider.cancel(); // changes state to CLOSED
        
        provider.streamText(" world");
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals(1, mockWebSocket.closeCommands.size());
        assertEquals("", getPendingText()); // buffer is cleared on cancel
    }

    @Test
    void testState_Failed_PreventsBufferMutation() throws Exception {
        setState("READY");
        provider.streamText("Hello"); // buffered
        
        setState("FAILED");
        provider.streamText(" world"); // should be ignored completely
        
        assertEquals("Hello", getPendingText()); // buffer unchanged
        assertEquals(0, mockWebSocket.sentTexts.size());
    }

    @Test
    void testState_FlushThenCancel() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        provider.flush(); // Sends "Hello", sends "flush"
        provider.cancel(); // Sends close
        
        assertEquals("Hello ", mockWebSocket.getSentText(0));
        assertEquals("{\"type\":\"flush\"}", mockWebSocket.flushCommands.get(0));
        assertEquals("Cancelled", mockWebSocket.closeCommands.get(0));
        
        // Ensure ordering: Text -> Flush -> Close
        List<String> order = mockWebSocket.allCommands;
        assertEquals("text", order.get(0));
        assertEquals("flush", order.get(1));
        assertEquals("close", order.get(2));
    }

    @Test
    void testState_FlushWhileReadyNoPendingText() throws Exception {
        setState("READY");
        provider.flush();
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals(1, mockWebSocket.flushCommands.size());
    }

    @Test
    void testState_FlushAfterClosed() throws Exception {
        setState("CLOSED");
        provider.flush();
        
        assertEquals(0, mockWebSocket.sentTexts.size());
        assertEquals(0, mockWebSocket.flushCommands.size());
    }

    @Test
    void testConcurrency_FlushOvertake() throws Exception {
        setState("READY");
        provider.streamText("Hello");
        
        // Run flush and streamText concurrently to test locking
        CountDownLatch latch = new CountDownLatch(1);
        
        Thread t1 = new Thread(() -> {
            try { latch.await(); provider.streamText(" "); } catch (Exception e) {}
        });
        Thread t2 = new Thread(() -> {
            try { latch.await(); provider.flush(); } catch (Exception e) {}
        });
        
        t1.start();
        t2.start();
        latch.countDown();
        t1.join();
        t2.join();
        
        List<String> order = mockWebSocket.allCommands;
        boolean flushAfterText = false;
        boolean textSent = false;
        
        for (String cmd : order) {
            if (cmd.equals("text")) textSent = true;
            if (cmd.equals("flush") && textSent) flushAfterText = true;
        }
        
        assertTrue(flushAfterText, "Flush command must always arrive AFTER the text payload");
        
        String sent = mockWebSocket.getSentText(0);
        assertTrue(sent.equals("Hello") || sent.equals("Hello "), "Sent text was: " + sent);
    }

    @Test
    void testMissingApiKeyReportsErrorImmediately() throws InterruptedException {
        SarvamStreamingTtsProvider localProvider = new SarvamStreamingTtsProvider("", objectMapper);

        AtomicReference<Throwable> error = new AtomicReference<>(null);
        CountDownLatch latch = new CountDownLatch(1);

        localProvider.setListener(new StreamingTtsProvider.TtsListener() {
            @Override public void onAudioChunk(byte[] audioData) {}
            @Override public void onComplete() {}
            @Override public void onError(Throwable t) { error.set(t); latch.countDown(); }
        });

        localProvider.startStream(new TtsConfig("en-IN", "aditya", "bulbul:v3"));

        assertTrue(latch.await(2, TimeUnit.SECONDS), "Should fail fast on missing API key");
        assertNotNull(error.get());
        assertTrue(error.get().getMessage().contains("API key"), 
                "Error message should mention API key: " + error.get().getMessage());
    }

    // Mock WebSocket Implementation for deterministic testing
    private class MockWebSocket implements WebSocket {
        
        public final List<String> sentTexts = Collections.synchronizedList(new ArrayList<>());
        public final List<String> flushCommands = Collections.synchronizedList(new ArrayList<>());
        public final List<String> closeCommands = Collections.synchronizedList(new ArrayList<>());
        public final List<String> allCommands = Collections.synchronizedList(new ArrayList<>()); // Tracks global invocation order

        public String getSentText(int index) throws Exception {
            String rawJson = sentTexts.get(index);
            ObjectNode node = (ObjectNode) objectMapper.readTree(rawJson);
            return node.get("data").get("text").asText();
        }

        @Override
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            String payload = data.toString();
            if (payload.contains("\"type\":\"text\"")) {
                sentTexts.add(payload);
                allCommands.add("text");
            } else if (payload.contains("\"type\":\"flush\"")) {
                flushCommands.add(payload);
                allCommands.add("flush");
            }
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            closeCommands.add(reason);
            allCommands.add("close");
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPing(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPong(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public void request(long n) {}

        @Override
        public String getSubprotocol() { return ""; }

        @Override
        public boolean isOutputClosed() { return false; }

        @Override
        public boolean isInputClosed() { return false; }

        @Override
        public void abort() {}
    }
    @Test
    void testConfigPayloadStructure() throws Exception {
        // v3 schema
        TtsConfig v3Config = new TtsConfig("hi-IN", "aditya", "bulbul:v3");
        String v3Payload = provider.buildConfigPayload(v3Config);
        assertTrue(v3Payload.contains("\"type\":\"config\""), "Should have type config");
        assertTrue(v3Payload.contains("\"language_code\":\"hi-IN\""), "Should have flat language_code");
        assertFalse(v3Payload.contains("\"parameters\":{"), "Should NOT have parameters wrapper");

        // v4 schema
        TtsConfig v4Config = new TtsConfig("en-IN", "amartya", "bulbul:v4-flash");
        String v4Payload = provider.buildConfigPayload(v4Config);
        assertTrue(v4Payload.contains("\"type\":\"config\""), "Should have type config");
        assertTrue(v4Payload.contains("\"language_code\":\"en-IN\""), "Should have flat language_code");
        assertFalse(v4Payload.contains("\"parameters\":{"), "Should NOT have parameters wrapper");

        // enhi mapping schema for v4-flash
        TtsConfig enhiConfig = new TtsConfig("enhi", "shubh_enhi_ads", "bulbul:v4-flash");
        String enhiPayload = provider.buildConfigPayload(enhiConfig);
        assertTrue(enhiPayload.contains("\"language_code\":\"hi-IN\""), "Should map enhi to hi-IN for v4-flash");
        assertTrue(enhiPayload.contains("\"speaker\":\"shubh_enhi_ads\""), "Should keep the original speaker");
    }
}
