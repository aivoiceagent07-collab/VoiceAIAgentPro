package com.voiceai.contact.domain.realtime.runtime;

public interface RealtimeAudioOutput {
    boolean sendAudio(byte[] audioData, int turnGeneration);
    void sendError(String code, String message);
    default void sendError(String code, String message, String category, boolean recoverable) {
        sendError(code, message);
    }
    void sendControlMessage(String json);
    void clearAudioQueue(int upToGeneration);
    java.util.concurrent.CompletableFuture<Void> awaitAudioQueueDrained();
    void closeSession();
}
