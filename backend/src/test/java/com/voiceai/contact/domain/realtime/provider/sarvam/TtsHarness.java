package com.voiceai.contact.domain.realtime.provider.sarvam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider.TtsListener;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

public class TtsHarness {
    public static void main(String[] args) throws Exception {
        System.out.println("Starting TTS Harness...");
        ObjectMapper mapper = new ObjectMapper();
        
        runTestCase("1. Short sentence", new String[]{"Hello! I can ", "help you today."}, mapper);
        runTestCase("2. Multi-sentence", new String[]{"Yes, I can help you ", "with that. ", "What would you ", "like to know?"}, mapper);
        runTestCase("3. Unpunctuated fragment", new String[]{"I will check ", "that for you "}, mapper);
        
        // 4. >60 chars with comma
        runTestCase("4. >60 char fallback", new String[]{
            "This is a very long response that goes on and on and on and on and on without a period",
            " but it does have a comma, so it should trigger the sixty character fallback correctly."
        }, mapper);
        
        // 5. >100 chars with no punctuation
        runTestCase("5. >100 char fallback", new String[]{
            "This is a very very long response that goes on and on and on and on and on and on and on and on and on and on and on and on and on and on without any punctuation whatsoever so it triggers the one hundred character fallback"
        }, mapper);

        // 6. Hindi text with devanagari boundaries and a trailing fragment
        runTestCase("6. Hindi text (en-IN config — known zero-byte upstream behavior)", new String[]{
            "नमस्ते। ", "आप कैसे हैं? ", "मैं"
        }, mapper);

        // ---------------------------------------------------------------
        // BLOCKER #1 regression cases: verify short valid words reach TTS
        // ---------------------------------------------------------------

        // 7. "No" — was incorrectly dropped by old trim().length() <= 2 rule
        runTestCase("7. 'No' — must reach Sarvam without 500", new String[]{"No"}, mapper);

        // 8. "OK" — was incorrectly dropped by old trim().length() <= 2 rule
        runTestCase("8. 'OK' — must reach Sarvam without 500", new String[]{"OK"}, mapper);

        // 9. "I" — was incorrectly dropped by old trim().length() <= 2 rule
        runTestCase("9. 'I' — must reach Sarvam without 500", new String[]{"I"}, mapper);

        // 10. Punctuation-only fragment — must be dropped BEFORE transmission (0 sends expected)
        runTestCase("10. '!' punct-only — must be dropped locally, never sent", new String[]{"!"}, mapper);

        System.out.println("All harness tests complete.");
        System.exit(0);
    }
    
    static void runTestCase(String name, String[] chunks, ObjectMapper mapper) throws Exception {
        System.out.println("\n========== Running: " + name + " ==========");
        String apiKey = System.getenv("SARVAM_API_KEY");
        SarvamStreamingTtsProvider provider = new SarvamStreamingTtsProvider(apiKey, mapper);
        
        AtomicInteger audioBytes = new AtomicInteger(0);
        
        provider.setListener(new TtsListener() {
            @Override
            public void onAudioChunk(byte[] audioData) {
                audioBytes.addAndGet(audioData.length);
                System.out.println("[HARNESS] Received Audio Bytes: " + audioData.length);
            }

            @Override
            public void onComplete() {
                System.out.println("[HARNESS] Complete");
            }

            @Override
            public void onError(Throwable error) {
                System.err.println("[HARNESS] Error: " + error.getMessage());
            }
        });
        
        provider.startStream(new TtsConfig("en-IN", "aditya", "bulbul:v3"));
        
        // Wait for ready
        Thread.sleep(3000);
        
        for (String chunk : chunks) {
            System.out.println("[HARNESS] Streaming chunk: " + chunk);
            provider.streamText(chunk);
            Thread.sleep(200);
        }
        
        provider.flush();
        
        // Wait for audio
        Thread.sleep(15000);
        System.out.println("[HARNESS] Total audio bytes received: " + audioBytes.get());
        provider.cancel();
        Thread.sleep(5000);
    }
}
