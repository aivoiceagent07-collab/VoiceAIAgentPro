package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SarvamTtsConnectionTest {

    @Test
    void testDirectConnection() throws Exception {
        String apiKey = System.getenv("SARVAM_API_KEY");
        if (apiKey == null || apiKey.isEmpty()) {
            System.err.println("SARVAM_API_KEY not set - skipping test");
            return;
        }

        ObjectMapper objectMapper = new ObjectMapper();
        CountDownLatch latch = new CountDownLatch(1);

        HttpClient client = HttpClient.newHttpClient();
        WebSocket.Builder builder = client.newWebSocketBuilder();
        builder.header("Api-Subscription-Key", apiKey);

        String uri = "wss://api.sarvam.ai/text-to-speech/ws?model=bulbul:v3&send_completion_event=true";
        System.out.println("Connecting to: " + uri);

        builder.buildAsync(URI.create(uri), new WebSocket.Listener() {
            private WebSocket ws;

            @Override
            public void onOpen(WebSocket webSocket) {
                System.out.println("onOpen called");
                this.ws = webSocket;
                
                try {
                    // Send Config
                    ObjectNode dataNode = objectMapper.createObjectNode();
                    dataNode.put("language_code", "hi-IN");
                    dataNode.put("speaker", "shubh");
                    
                    ObjectNode configMsg = objectMapper.createObjectNode();
                    configMsg.put("type", "config");
                    configMsg.set("data", dataNode);
                    
                    String configStr = configMsg.toString();
                    System.out.println("Sending config: " + configStr);
                    webSocket.sendText(configStr, true).join();
                    System.out.println("Config sent");

                    // Send text
                    ObjectNode textData = objectMapper.createObjectNode();
                    textData.put("text", "Hello, world!");
                    
                    ObjectNode textMsg = objectMapper.createObjectNode();
                    textMsg.put("type", "text");
                    textMsg.set("data", textData);
                    
                    String textStr = textMsg.toString();
                    System.out.println("Sending text: " + textStr);
                    webSocket.sendText(textStr, true).join();
                    System.out.println("Text sent");
                    
                    // Send flush
                    ObjectNode flushMsg = objectMapper.createObjectNode();
                    flushMsg.put("type", "flush");
                    String flushStr = flushMsg.toString();
                    System.out.println("Sending flush: " + flushStr);
                    webSocket.sendText(flushStr, true).join();
                    System.out.println("Flush sent");


                } catch (Exception e) {
                    e.printStackTrace();
                }
                
                WebSocket.Listener.super.onOpen(webSocket);
            }

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                String str = data.toString();
                System.out.println("onText: " + (str.length() > 100 ? str.substring(0, 100) + "..." : str));
                latch.countDown();
                return WebSocket.Listener.super.onText(webSocket, data, last);
            }


            @Override
            public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                System.out.println("onBinary: " + data.remaining() + " bytes");
                return WebSocket.Listener.super.onBinary(webSocket, data, last);
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                System.out.println("onClose: " + statusCode + " " + reason);
                latch.countDown();
                return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                System.out.println("onError: " + error.getMessage());
                error.printStackTrace();
                latch.countDown();
                WebSocket.Listener.super.onError(webSocket, error);
            }
        }).join();

        latch.await(10, TimeUnit.SECONDS);
    }
}
