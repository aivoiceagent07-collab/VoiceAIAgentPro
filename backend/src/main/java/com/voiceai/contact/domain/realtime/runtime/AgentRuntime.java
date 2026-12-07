package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.SttEvent;
import com.voiceai.contact.domain.realtime.provider.config.LlmConfig;
import com.voiceai.contact.domain.realtime.provider.openrouter.OpenRouterApiException;
import com.voiceai.contact.domain.realtime.provider.config.SttConfig;
import com.voiceai.contact.domain.realtime.provider.config.TtsConfig;
import com.voiceai.contact.domain.realtime.metrics.VoiceMetricsRecord;
import com.voiceai.contact.domain.realtime.metrics.VoiceMetricsService;
import com.voiceai.contact.domain.realtime.metrics.VoiceTurnMetricsCollector;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

public class AgentRuntime {
    
    private static final Logger log = LoggerFactory.getLogger(AgentRuntime.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();
    
    private final ObjectProvider<StreamingSttProvider> sttProviderFactory;
    private volatile StreamingSttProvider sttProvider;
    private final StreamingLlmProvider llmProvider;
    private final ObjectProvider<StreamingTtsProvider> ttsProviderFactory;
    private StreamingTtsProvider ttsProvider;
    private final TurnController turnController;
    private AgentRuntimeConfig config;
    private RealtimeAudioOutput audioOutput;

    // STT Lifecycle and Resilience
    private final AtomicInteger sttGeneration = new AtomicInteger(1);
    private final AtomicBoolean reconnectPending = new AtomicBoolean(false);
    private final AtomicBoolean isClosed = new AtomicBoolean(false);
    private final AtomicBoolean sttFatalFailure = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);
    private final ScheduledExecutorService reconnectExecutor = Executors.newSingleThreadScheduledExecutor();

    private final ConversationSilenceConfig silenceConfig;
    private final ScheduledExecutorService silenceExecutor = Executors.newSingleThreadScheduledExecutor();
    private java.util.concurrent.ScheduledFuture<?> currentSilenceTask;
    private final AtomicBoolean isListening = new AtomicBoolean(true);
    private final AtomicBoolean hasGeneratedFarewell = new AtomicBoolean(false);

    public enum ClosingState {
        NONE, CLOSING_TTS, CLOSING_AUDIO_DRAIN, CLOSING_PLAYBACK, TERMINATING, TERMINATED
    }
    public enum IntentClass {
        END_CONVERSATION, CONTINUE_CONVERSATION, CANCEL_CURRENT_REQUEST, UNCERTAIN
    }
    private final AtomicReference<ClosingState> closingState = new AtomicReference<>(ClosingState.NONE);
    private final java.util.concurrent.atomic.AtomicLong closingGeneration = new java.util.concurrent.atomic.AtomicLong(0);

    private boolean acceptsConversationInput() {
        return closingState.get() == ClosingState.NONE;
    }

    private boolean tryCancelClosingForBargeIn() {
        while (true) {
            ClosingState currentState = closingState.get();
            if (currentState == ClosingState.NONE) {
                return true;
            }
            if (currentState == ClosingState.CLOSING_TTS || 
                currentState == ClosingState.CLOSING_AUDIO_DRAIN || 
                currentState == ClosingState.CLOSING_PLAYBACK) {
                
                if (closingState.compareAndSet(currentState, ClosingState.NONE)) {
                    long gen = closingGeneration.incrementAndGet();
                    log.info("[CLOSING_BARGE_IN] state={} generation={}", currentState, gen);
                    
                    cancelSilenceTimer();
                    if (activeTtsCanceller != null) {
                        activeTtsCanceller.run();
                        activeTtsCanceller = null;
                    }
                    if (audioOutput != null) {
                        audioOutput.clearAudioQueue(utteranceCounter.get());
                        ObjectNode bargeNode = objectMapper.createObjectNode();
                        bargeNode.put("event", "barge_in");
                        audioOutput.sendControlMessage(bargeNode.toString());
                    }
                    return true;
                }
            } else {
                return false;
            }
        }
    }

    public void acknowledgeClosingPlayback() {
        if (closingState.get() == ClosingState.CLOSING_PLAYBACK) {
            terminateSession("USER_SILENCE");
        }
    }

    private final VoiceMetricsService metricsService;
    private final AtomicReference<VoiceTurnMetricsCollector> activeTurnCollector = new AtomicReference<>(null);
    private volatile String testCaseId = "";

    public AgentRuntime(
            ObjectProvider<StreamingSttProvider> sttProviderFactory, 
            StreamingLlmProvider llmProvider, 
            ObjectProvider<StreamingTtsProvider> ttsProviderFactory,
            TurnController turnController,
            ConversationSilenceConfig silenceConfig) {
        this(sttProviderFactory, llmProvider, ttsProviderFactory, turnController, silenceConfig, null);
    }

    public AgentRuntime(
            ObjectProvider<StreamingSttProvider> sttProviderFactory,
            StreamingLlmProvider llmProvider,
            ObjectProvider<StreamingTtsProvider> ttsProviderFactory,
            TurnController turnController,
            ConversationSilenceConfig silenceConfig,
            VoiceMetricsService metricsService) {
        this.sttProviderFactory = sttProviderFactory;
        this.sttProvider = sttProviderFactory.getObject();
        this.llmProvider = llmProvider;
        this.ttsProviderFactory = ttsProviderFactory;
        this.turnController = turnController;
        this.silenceConfig = silenceConfig;
        this.metricsService = metricsService != null ? metricsService : new VoiceMetricsService();
    }

    public void setTestCaseId(String testCaseId) {
        this.testCaseId = testCaseId != null ? testCaseId : "";
    }

    public VoiceMetricsService getMetricsService() {
        return metricsService;
    }

    public VoiceTurnMetricsCollector getActiveTurnCollector() {
        return activeTurnCollector.get();
    }

    private String getSttMode(String language) {
        if ("enhi".equalsIgnoreCase(language) || "auto".equalsIgnoreCase(language)) {
            return "codemix";
        }
        return "transcribe";
    }

    private boolean isExplicitClose(String text) {
        if (text == null) return false;
        String lower = text.toLowerCase().trim();
        String cleaned = lower.replaceAll("[^\\p{L}\\p{M}\\s']", "");
        return cleaned.matches(".*\\b(disconnect|hang up|end( the)? call|call kaat|phone kaat|call cut|phone rakh)\\b.*")
            || cleaned.matches(".*(कॉल काट|फ़ोन रख|फोन रख|डिसकनेक्ट).*");
    }

    private VoiceTurnMetricsCollector startOrGetTurnCollector(String turnId) {
        VoiceTurnMetricsCollector collector = activeTurnCollector.get();
        if (collector != null && !collector.isFinalized()) {
            return collector;
        }
        collector = metricsService.createTurnCollector(
                sessionId,
                turnId,
                config != null && config.agentId() != null ? config.agentId().toString() : "",
                testCaseId
        );
        if (config != null) {
            collector.setConfig(
                    config.sttModel(),
                    config.language(),
                    getSttMode(config.language()),
                    config.ttsModel(),
                    config.language(),
                    config.voiceId()
            );
        }
        if (sttProvider != null && sttProvider.getConnectionLatencyMs() != null) {
            collector.recordSttConnectionTime(sttProvider.getConnectionLatencyMs());
        }
        activeTurnCollector.set(collector);
        return collector;
    }

    private void finalizeAndRecord(VoiceTurnMetricsCollector collector, VoiceMetricsRecord record) {
        if (record != null) {
            metricsService.recordTurn(record);
        }
        if (collector != null) {
            activeTurnCollector.compareAndSet(collector, null);
        }
    }
    
    private String sessionId;
    private final AtomicInteger utteranceCounter = new AtomicInteger(0);
    private final AtomicInteger firstPromptCounter = new AtomicInteger(0);
    private final AtomicInteger closingPromptCounter = new AtomicInteger(0);
    private long lastLlmStartTime = 0;
    private long lastTtsStartTime = 0;
    private Runnable activeTtsCanceller;

    private final AtomicReference<String> lastFinalizedText = new AtomicReference<>(null);
    private final AtomicBoolean turnHasNewActivity = new AtomicBoolean(true);
    private ConversationContext conversationContext;

    public void initialize(String sessionId, AgentRuntimeConfig config, RealtimeAudioOutput audioOutput) {
        this.sessionId = sessionId;
        this.config = config;
        this.audioOutput = audioOutput;
        this.conversationContext = new ConversationContext(sessionId, "conv-" + System.currentTimeMillis());
        
        attachSttListener(this.sttProvider, sttGeneration.get());
    }

    private void attachSttListener(StreamingSttProvider provider, int generation) {
        provider.setListener(new StreamingSttProvider.SttListener() {
            @Override
            public void onPartialTranscript(SttEvent event) {
                if (generation != sttGeneration.get() || isClosed.get()) return;
                if (!acceptsConversationInput()) return;
                log.info("[STT] PARTIAL text=\"{}\" id={}", event.getText(), event.getProviderUtteranceId());
                turnHasNewActivity.set(true);
                cancelSilenceTimer();

                VoiceTurnMetricsCollector collector = activeTurnCollector.get();
                if (collector == null || collector.isFinalized()) {
                    int nextUtterance = utteranceCounter.get() + 1;
                    collector = startOrGetTurnCollector("turn-" + nextUtterance);
                }
                collector.recordFirstPartialTranscript();
            }

            @Override
            public void onFinalTranscript(SttEvent event) {
                if (generation != sttGeneration.get() || isClosed.get()) return;
                if (!tryCancelClosingForBargeIn()) {
                    log.info("[CLOSING_INPUT_IGNORED] state={} event=FINAL_TRANSCRIPT text=\"{}\"", closingState.get(), event.getText());
                    return;
                }
                exitListeningState();
                String text = event.getText();
                if (text == null || text.trim().isEmpty()) return;
                
                String currentId = event.getProviderUtteranceId();
                if (currentId != null && !currentId.isEmpty()) {
                    if (!turnHasNewActivity.getAndSet(false) && currentId.equals(lastFinalizedText.get())) {
                        log.info("[STT] FINAL_DUPLICATE id={}", currentId);
                        return;
                    }
                    lastFinalizedText.set(currentId);
                } else {
                    if (!turnHasNewActivity.getAndSet(false) && text.equals(lastFinalizedText.get())) {
                        log.info("[STT] FINAL_DUPLICATE text=\"{}\"", text);
                        return;
                    }
                    lastFinalizedText.set(text);
                }

                if (activeTtsCanceller != null) {
                    activeTtsCanceller.run();
                    activeTtsCanceller = null;
                }
                
                int utteranceIdx = utteranceCounter.incrementAndGet();
                String turnId = "turn-" + utteranceIdx;
                log.info("[Pipeline] STT_FINAL sessionId={} utteranceIdx={} text=\"{}\"", sessionId, utteranceIdx, text);

                VoiceTurnMetricsCollector collector = activeTurnCollector.get();
                if (collector == null || collector.isFinalized()) {
                    collector = startOrGetTurnCollector(turnId);
                }
                collector.recordSttFinal(text, event.getConfidence() != null ? String.valueOf(event.getConfidence()) : null, metricsService.isLogSanitizedTranscripts());
                
                conversationContext.addUserTurn(turnId, text);
                log.info("[CONTEXT] USER_TURN_ADDED conversationId={} turnId={}", conversationContext.getConversationId(), turnId);
                
                ObjectNode userTextNode = objectMapper.createObjectNode();
                userTextNode.put("event", "transcript");
                userTextNode.put("role", "user");
                userTextNode.put("text", text);
                userTextNode.put("turnId", turnId);
                userTextNode.put("generation", utteranceIdx);
                audioOutput.sendControlMessage(userTextNode.toString());

                turnController.startTurn();
                log.info("[TURN] START turnId={}", utteranceIdx);

                final long intentClassifyStart = System.nanoTime();
                final IntentClass intentClass = classifyIntent(text);
                double intentMs = (System.nanoTime() - intentClassifyStart) / 1_000_000.0;
                collector.recordIntentClassified(intentClass.name(), isExplicitClose(text), intentMs);

                if (intentClass == IntentClass.UNCERTAIN) {
                    log.info("[Pipeline] Intent uncertain, invoking semantic classifier for text: \"{}\"", text);
                    classifyIntentAndProcess(text, utteranceIdx, turnId, intentClassifyStart, collector);
                } else {
                    processTurnWithIntent(text, utteranceIdx, turnId, intentClass, collector);
                }
            }

            private void classifyIntentAndProcess(String text, int utteranceIdx, String turnId, long intentClassifyStart, VoiceTurnMetricsCollector turnCollector) {
                List<ChatMessage> msgs = new java.util.ArrayList<>();
                msgs.add(new ChatMessage("system", "You are an intent classifier. The user just said: \"" + text + "\". Based on the context, does the user want to end the conversation entirely, continue the conversation, or cancel their current request without ending the conversation? A standalone polite 'Thank you' (or 'dhanyawad') with no other context should be treated as CONTINUE_CONVERSATION. However, explicit closing statements like 'No, thank you', 'Never mind, thank you', 'नहीं, धन्यवाद।', 'नहीं धन्यवाद', or 'nhi dhanyawad' MUST be treated as END_CONVERSATION. Output EXACTLY ONE of the following: END_CONVERSATION, CONTINUE_CONVERSATION, CANCEL_CURRENT_REQUEST. Do not output anything else."));
                
                // Add recent context if available
                if (conversationContext != null) {
                    List<ChatMessage> recentMsgs = conversationContext.getMessagesForLlm();
                    int start = Math.max(0, recentMsgs.size() - 3);
                    for (int i = start; i < recentMsgs.size(); i++) {
                        msgs.add(recentMsgs.get(i));
                    }
                }
                msgs.add(new ChatMessage("user", text));

                llmProvider.setListener(new StreamingLlmProvider.LlmListener() {
                    private StringBuilder result = new StringBuilder();
                    @Override
                    public void onToken(String token) {
                        if (turnController.isActive() && utteranceCounter.get() == utteranceIdx) {
                            result.append(token);
                        }
                    }
                    @Override
                    public void onComplete() {
                        if (utteranceCounter.get() != utteranceIdx || !turnController.isActive()) return;
                        String res = result.toString().trim().toUpperCase();
                        IntentClass intent = IntentClass.CONTINUE_CONVERSATION;
                        if (res.contains("END_CONVERSATION") || res.contains("END CONVERSATION")) intent = IntentClass.END_CONVERSATION;
                        else if (res.contains("CANCEL_CURRENT_REQUEST") || res.contains("CANCEL CURRENT REQUEST")) intent = IntentClass.CANCEL_CURRENT_REQUEST;
                        
                        double totalIntentMs = (System.nanoTime() - intentClassifyStart) / 1_000_000.0;
                        if (turnCollector != null) {
                            turnCollector.recordIntentClassified(intent.name(), isExplicitClose(text), totalIntentMs);
                        }
                        log.info("[Pipeline] Semantic classification result for text \"{}\" is {}", text, intent);
                        processTurnWithIntent(text, utteranceIdx, turnId, intent, turnCollector);
                    }
                    @Override
                    public void onError(Throwable t) {
                        if (utteranceCounter.get() != utteranceIdx || !turnController.isActive()) return;
                        double totalIntentMs = (System.nanoTime() - intentClassifyStart) / 1_000_000.0;
                        if (turnCollector != null) {
                            turnCollector.recordIntentClassified(IntentClass.CONTINUE_CONVERSATION.name(), isExplicitClose(text), totalIntentMs);
                        }
                        log.error("[Pipeline] Semantic classification failed, defaulting to CONTINUE", t);
                        processTurnWithIntent(text, utteranceIdx, turnId, IntentClass.CONTINUE_CONVERSATION, turnCollector);
                    }
                });
                
                // Use a lower temperature for classification
                llmProvider.streamChat(msgs, new LlmConfig(config.llmModel(), 0.0, "",
                        LlmConfig.Kind.CLASSIFIER, sessionId, turnId));
            }

            private void processTurnWithIntent(String text, int utteranceIdx, String turnId, IntentClass intent, VoiceTurnMetricsCollector turnCollector) {
                final boolean isClosingIntent = (intent == IntentClass.END_CONVERSATION);
                
                if (isClosingIntent) {
                    log.info("[Pipeline] Recognized explicit closing intent from user: \"{}\"", text);
                    if (hasGeneratedFarewell.getAndSet(true)) {
                        log.info("[Pipeline] Duplicate closing intent detected. Skipping LLM and proceeding to drain.");
                        if (closingState.compareAndSet(ClosingState.NONE, ClosingState.CLOSING_TTS)) {
                            long currentGen = closingGeneration.incrementAndGet();
                            beginClosingAudioDrain(currentGen, new AtomicBoolean(false));
                        }
                        return;
                    }
                } else {
                    hasGeneratedFarewell.set(false);
                }

                if (intent == IntentClass.CANCEL_CURRENT_REQUEST) {
                    log.info("[Pipeline] User cancelled current request: \"{}\"", text);
                }
                
                final StreamingTtsProvider turnTtsProvider = ttsProviderFactory.getObject();
                ttsProvider = turnTtsProvider;
                AtomicInteger audioBytesSentThisTurn = new AtomicInteger(0);
                AtomicBoolean isTerminal = new AtomicBoolean(false);
                AtomicBoolean isCancelled = new AtomicBoolean(false);
                
                activeTtsCanceller = () -> {
                    isCancelled.set(true);
                    log.info("[TURN] CANCEL turnId={} reason=barge_in", utteranceIdx);
                    if (turnCollector != null && !turnCollector.isFinalized()) {
                        VoiceMetricsRecord rec = turnCollector.cancel("BARGE_IN");
                        finalizeAndRecord(turnCollector, rec);
                    }
                    turnTtsProvider.cancel();
                    llmProvider.cancel();
                };
                
                turnTtsProvider.setListener(new StreamingTtsProvider.TtsListener() {
                    @Override
                    public void onAudioChunk(byte[] audioData) {
                        if (isCancelled.get() || isTerminal.get()) return;
                        if (turnCollector != null) {
                            turnCollector.recordTtsAudioChunk(audioData.length);
                        }
                        long latency = System.currentTimeMillis() - lastTtsStartTime;
                        boolean accepted = audioOutput.sendAudio(audioData, utteranceIdx);
                        if (!accepted) {
                            if (isCancelled.get()) return;
                            log.warn("[Pipeline] AUDIO_OVERFLOW sessionId={} utteranceIdx={}", sessionId, utteranceIdx);
                            isCancelled.set(true);
                            if (turnCollector != null && !turnCollector.isFinalized()) {
                                VoiceMetricsRecord rec = turnCollector.fail("TTS", "audio_overflow", "Audio queue limit exceeded");
                                finalizeAndRecord(turnCollector, rec);
                            }
                            turnTtsProvider.cancel();
                            llmProvider.cancel();
                            audioOutput.sendError("audio_overflow", "Audio queue limit exceeded. Connection is too slow.");
                        } else {
                            audioBytesSentThisTurn.addAndGet(audioData.length);
                        }
                    }

                    @Override
                    public void onComplete() {
                        if (isCancelled.get()) return;
                        if (utteranceCounter.get() != utteranceIdx) {
                            log.info("[Pipeline] Ignoring stale TTS onComplete for utteranceIdx={}", utteranceIdx);
                            return;
                        }
                        if (isTerminal.compareAndSet(false, true)) {
                            if (turnCollector != null) {
                                turnCollector.recordTtsComplete();
                                if (turnTtsProvider.getConnectionLatencyMs() != null) {
                                    turnCollector.recordTtsConnectionTime(turnTtsProvider.getConnectionLatencyMs());
                                }
                            }
                            int bytesSent = audioBytesSentThisTurn.get();
                            if (bytesSent == 0) {
                                log.error("[Pipeline] TTS_SILENT sessionId={} utteranceIdx={} — TTS provider completed with 0 audio bytes", sessionId, utteranceIdx);
                                audioOutput.sendError("tts_silent", "Text-to-speech provider completed without generating audio");
                            }
                            
                            if (isClosingIntent) {
                                if (closingState.compareAndSet(ClosingState.NONE, ClosingState.CLOSING_TTS)) {
                                    long currentGen = closingGeneration.incrementAndGet();
                                    log.info("[Pipeline] Explicit closing intent recognized, starting closing audio drain.");
                                    beginClosingAudioDrain(currentGen, isCancelled);
                                } else {
                                    enterListeningState();
                                }
                            } else {
                                enterListeningState();
                            }
                        }
                    }

                    @Override
                    public void onError(Throwable t) {
                        if (isCancelled.get()) return;
                        if (utteranceCounter.get() != utteranceIdx) {
                            log.info("[Pipeline] Ignoring stale TTS onError for utteranceIdx={}", utteranceIdx);
                            return;
                        }
                        if (isTerminal.compareAndSet(false, true)) {
                            log.error("[Pipeline] TTS_ERROR sessionId={} utteranceIdx={}", sessionId, utteranceIdx, t);
                            if (turnCollector != null && !turnCollector.isFinalized()) {
                                VoiceMetricsRecord rec = turnCollector.fail("TTS", "tts_failed", t.getMessage());
                                finalizeAndRecord(turnCollector, rec);
                            }
                            turnController.cancelTurn();
                            audioOutput.sendError("tts_failed", "Text-to-speech generation failed: " + t.getMessage());
                            turnTtsProvider.cancel();
                            enterListeningState();
                        }
                    }
                });
                
                if (turnCollector != null) {
                    turnCollector.recordTtsStart();
                }
                turnTtsProvider.startStream(new TtsConfig(config.language(), config.voiceId(), config.ttsModel()));
                
                log.info("[LLM] START turnId={}", utteranceIdx);
                lastLlmStartTime = System.currentTimeMillis();
                if (turnCollector != null) {
                    turnCollector.recordLlmStart();
                }
                
                String asstTurnId = "asst-" + utteranceIdx;
                conversationContext.beginAssistantTurn(asstTurnId);
                log.info("[CONTEXT] ASSISTANT_TURN_STARTED conversationId={} turnId={}", conversationContext.getConversationId(), asstTurnId);
                
                final StreamingTtsProvider currentTtsProvider = turnTtsProvider;
                final int currentUtteranceIdx = utteranceIdx;
                
                llmProvider.setListener(new StreamingLlmProvider.LlmListener() {
                    private int currentResponseLength = 0;
                    private StringBuilder currentResponseText = new StringBuilder();
                    private boolean ttsStreamStarted = false;

                    @Override
                    public void onToken(String token) {
                        if (turnController.isActive() && utteranceCounter.get() == currentUtteranceIdx) {
                            if (turnCollector != null) {
                                turnCollector.recordLlmFirstToken();
                            }
                            currentResponseLength += token.length();
                            currentResponseText.append(token);
                            conversationContext.appendAssistantText(token);
                            if (!ttsStreamStarted) {
                                log.info("[Pipeline] TTS_STREAM_STARTED sessionId={} utteranceIdx={}", sessionId, currentUtteranceIdx);
                                ttsStreamStarted = true;
                            }
                            log.info("[Pipeline] TTS_TOKEN sessionId={} utteranceIdx={} textLength={}", sessionId, currentUtteranceIdx, token.length());
                            lastTtsStartTime = System.currentTimeMillis();
                            currentTtsProvider.streamText(token);
                        }
                    }

                    @Override
                    public void onComplete() {
                        onComplete("unknown");
                    }

                    @Override
                    public void onComplete(String finishReason) {
                        onComplete(finishReason, null);
                    }

                    @Override
                    public void onComplete(String finishReason, Integer outputTokens) {
                        if (utteranceCounter.get() != currentUtteranceIdx || !turnController.isActive()
                                || isCancelled.get() || isTerminal.get()) return;
                        turnController.cancelTurn();
                        
                        long latency = System.currentTimeMillis() - lastLlmStartTime;
                        log.info("[Pipeline] LLM_END sessionId={} utteranceIdx={} responseLength={} latencyMs={} finishReason={}",
                                sessionId, currentUtteranceIdx, currentResponseLength, latency, finishReason);
                        if (turnCollector != null) {
                            turnCollector.recordLlmComplete(outputTokens);
                        }
                        
                        ObjectNode asstTextNode = objectMapper.createObjectNode();
                        asstTextNode.put("event", "transcript");
                        asstTextNode.put("role", "assistant");
                        asstTextNode.put("text", currentResponseText.toString());
                        asstTextNode.put("turnId", asstTurnId);
                        asstTextNode.put("generation", currentUtteranceIdx);
                        audioOutput.sendControlMessage(asstTextNode.toString());
                        
                        conversationContext.completeAssistantTurn();
                        log.info("[CONTEXT] ASSISTANT_TURN_COMPLETED conversationId={}", conversationContext.getConversationId());
                        
                        currentResponseLength = 0;
                        currentResponseText.setLength(0);
                        ttsStreamStarted = false;
                        
                        log.info("[Pipeline] TTS_FLUSH sessionId={} utteranceIdx={}", sessionId, currentUtteranceIdx);
                        currentTtsProvider.flush();
                    }

                    @Override
                    public void onError(Throwable t) {
                        if (utteranceCounter.get() != currentUtteranceIdx || isCancelled.get()
                                || !isTerminal.compareAndSet(false, true)) return;
                        log.error("[Pipeline] LLM_ERROR sessionId={} utteranceIdx={}", sessionId, currentUtteranceIdx, t);
                        OpenRouterApiException providerError = t instanceof OpenRouterApiException error ? error : null;
                        String category = providerError == null ? "unknown" : providerError.categoryCode();
                        if (turnCollector != null && !turnCollector.isFinalized()) {
                            VoiceMetricsRecord rec = turnCollector.fail("LLM", "llm_" + category, null);
                            finalizeAndRecord(turnCollector, rec);
                        }
                        turnController.cancelTurn();
                        currentTtsProvider.cancel();
                        conversationContext.cancelAssistantTurn();
                        audioOutput.clearAudioQueue(currentUtteranceIdx);
                        String message = providerError != null
                                ? providerError.getMessage()
                                : "The language model could not complete the response.";
                        audioOutput.sendError("llm_failed", message, category,
                                providerError == null || !providerError.isTerminal());
                        enterListeningState();
                    }
                });

                List<ChatMessage> messages = conversationContext.getMessagesForLlm();
                log.info("[LLM] CONTEXT_MESSAGES count={}", messages.size());
                
                String turnSystemPrompt = config.systemPrompt();
                if (intent == IntentClass.CANCEL_CURRENT_REQUEST) {
                    turnSystemPrompt += "\n\n[System Instruction for this turn ONLY: The user just stated they want to cancel or ignore their previous request. Acknowledge this briefly and ask how else you can help.]";
                }
                
                llmProvider.streamChat(messages, new LlmConfig(config.llmModel(), config.llmTemperature(),
                        turnSystemPrompt, LlmConfig.Kind.CONVERSATION, sessionId, turnId));
            }

            @Override
            public void onSpeechStart(SttEvent event) {
                if (generation != sttGeneration.get() || isClosed.get()) return;
                if (!tryCancelClosingForBargeIn()) {
                    log.info("[CLOSING_INPUT_IGNORED] state={} event=SPEECH_START", closingState.get());
                    return;
                }
                log.info("STT VAD: Speech Started id={}", event.getProviderUtteranceId());
                turnHasNewActivity.set(true);
                exitListeningState();
                
                // Finalize previous turn if still open
                VoiceTurnMetricsCollector prev = activeTurnCollector.get();
                if (prev != null && !prev.isFinalized()) {
                    VoiceMetricsRecord rec = prev.cancel("BARGE_IN");
                    finalizeAndRecord(prev, rec);
                }

                int nextUtterance = utteranceCounter.get() + 1;
                VoiceTurnMetricsCollector newCollector = startOrGetTurnCollector("turn-" + nextUtterance);
                newCollector.recordUserSpeechStart();

                ObjectNode bargeNode = objectMapper.createObjectNode();
                bargeNode.put("event", "barge_in");
                audioOutput.sendControlMessage(bargeNode.toString());
                
                turnController.cancelTurn();
                llmProvider.cancel();
                audioOutput.clearAudioQueue(utteranceCounter.get());
                if (conversationContext != null) {
                    conversationContext.cancelAssistantTurn();
                    log.info("[CONTEXT] ASSISTANT_TURN_CANCELLED conversationId={}", conversationContext.getConversationId());
                }
                if (activeTtsCanceller != null) {
                    activeTtsCanceller.run();
                    activeTtsCanceller = null;
                }
            }

            @Override
            public void onSpeechEnd(SttEvent event) {
                if (generation != sttGeneration.get() || isClosed.get()) return;
                log.info("STT VAD: Speech Ended id={}", event.getProviderUtteranceId());
                VoiceTurnMetricsCollector collector = activeTurnCollector.get();
                if (collector != null) {
                    collector.recordUserSpeechEnd();
                }
            }

            @Override
            public void onTimeout() {
                if (generation != sttGeneration.get() || isClosed.get()) return;
                log.info("[Pipeline] STT_TIMEOUT sessionId={} generation={} - Triggering STT reconnect", sessionId, generation);
                scheduleSttReconnect("TIMEOUT", generation);
            }

            @Override
            public void onError(Throwable t) {
                if (generation != sttGeneration.get() || isClosed.get()) return;

                VoiceTurnMetricsCollector collector = activeTurnCollector.get();
                if (collector != null && !collector.isFinalized()) {
                    VoiceMetricsRecord rec = collector.fail("STT", "stt_error", t.getMessage());
                    finalizeAndRecord(collector, rec);
                }

                if (t instanceof IllegalStateException && t.getMessage() != null && t.getMessage().startsWith("Fatal STT Error")) {
                    log.error("[Pipeline] FATAL_STT_ERROR sessionId={} generation={} - {}", sessionId, generation, t.getMessage());
                    sttFatalFailure.set(true);
                    audioOutput.sendError("stt_fatal_error", "Microphone input cannot be processed due to configuration error.");
                    try {
                        if (sttProvider != null) sttProvider.stopStream();
                    } catch (Exception ignore) {}
                    return;
                }

                log.error("[Pipeline] STT_ERROR sessionId={} generation={} - Triggering STT reconnect", sessionId, generation, t);
                scheduleSttReconnect("ERROR", generation);
            }
        });
    }

    private void scheduleSttReconnect(String reason, int triggerGeneration) {
        if (isClosed.get()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=closed", sessionId);
            return;
        }
        if (sttFatalFailure.get()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=fatal_failure", sessionId);
            return;
        }
        if (!acceptsConversationInput()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=closing_locked", sessionId);
            return;
        }
        if (reconnectPending.compareAndSet(false, true)) {
            if (triggerGeneration != sttGeneration.get()) {
                reconnectPending.set(false);
                return;
            }
            int attempt = reconnectAttempts.incrementAndGet();
            int delayMs = attempt == 1 ? 0 : Math.min((int)Math.pow(2, attempt - 2) * 500, 5000);
            int currentGeneration = sttGeneration.get();
            log.info("[Pipeline] STT_RECONNECT_SCHEDULED session={} generation={} reason={} attempt={} delayMs={}", 
                     sessionId, currentGeneration, reason, attempt, delayMs);
            
            if (delayMs == 0) {
                performSttReconnect(attempt, currentGeneration);
            } else {
                reconnectExecutor.schedule(() -> performSttReconnect(attempt, currentGeneration), delayMs, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void performSttReconnect(int attempt, int expectedGeneration) {
        log.info("[Pipeline] PERFORM_STT_RECONNECT_ENTER attempt={} expectedGen={} currentGen={}", attempt, expectedGeneration, sttGeneration.get());
        if (isClosed.get()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=closed", sessionId);
            reconnectPending.set(false);
            return;
        }
        if (sttFatalFailure.get()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=fatal_failure", sessionId);
            reconnectPending.set(false);
            return;
        }
        if (!acceptsConversationInput()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=closing_locked", sessionId);
            reconnectPending.set(false);
            return;
        }
        
        if (expectedGeneration != sttGeneration.get()) {
            log.info("[Pipeline] STT_RECONNECT_ABORTED session={} reason=generation_mismatch expected={} actual={}", sessionId, expectedGeneration, sttGeneration.get());
            reconnectPending.set(false);
            return;
        }
        
        int newGen = sttGeneration.incrementAndGet();
        log.info("[Pipeline] STT_RECONNECT_START session={} generation={} attempt={}", sessionId, newGen, attempt);
        
        try {
            if (this.sttProvider != null) {
                try {
                    this.sttProvider.stopStream();
                } catch (Exception e) {
                    log.warn("[Pipeline] Error stopping old STT provider during reconnect", e);
                }
            }
            
            this.sttProvider = sttProviderFactory.getObject();
            attachSttListener(this.sttProvider, newGen);
            this.sttProvider.startStream(new SttConfig(config.language(), config.sttModel()));
            
            reconnectAttempts.set(0);
            reconnectPending.set(false);
            log.info("[Pipeline] STT_RECONNECT_READY session={} generation={}", sessionId, newGen);
            log.info("[Pipeline] STT_GENERATION_REPLACED session={} newGeneration={}", sessionId, newGen);
        } catch (Exception e) {
            log.error("[Pipeline] STT_RECONNECT_FAILED session={} generation={} attempt={}", sessionId, newGen, attempt, e);
            reconnectPending.set(false);
            if (!isClosed.get()) {
                scheduleSttReconnect("RECONNECT_ERROR", newGen);
            }
        }
    }

    public void startSession() {
        sttProvider.startStream(new SttConfig(config.language(), config.sttModel()));
        
        String greeting = config.openingGreeting();
        if (greeting != null && !greeting.trim().isEmpty()) {
            playOpeningGreeting(greeting.trim());
        } else {
            enterListeningState();
        }
    }

    private void playOpeningGreeting(String greeting) {
        int utteranceIdx = utteranceCounter.incrementAndGet();
        String turnId = "turn-" + utteranceIdx;
        log.info("[Pipeline] START_OPENING_GREETING sessionId={} utteranceIdx={} greeting=\"{}\"", sessionId, utteranceIdx, greeting);
        
        turnController.startTurn();
        final StreamingTtsProvider turnTtsProvider = ttsProviderFactory.getObject();
        ttsProvider = turnTtsProvider;
        AtomicInteger audioBytesSentThisTurn = new AtomicInteger(0);
        AtomicBoolean isTerminal = new AtomicBoolean(false);
        AtomicBoolean isCancelled = new AtomicBoolean(false);
        
        activeTtsCanceller = () -> {
            isCancelled.set(true);
            log.info("[TURN] CANCEL turnId={} reason=barge_in", utteranceIdx);
            turnTtsProvider.cancel();
            llmProvider.cancel();
        };

        turnTtsProvider.setListener(new StreamingTtsProvider.TtsListener() {
            @Override
            public void onAudioChunk(byte[] audioData) {
                if (isCancelled.get()) return;
                audioBytesSentThisTurn.addAndGet(audioData.length);
                boolean accepted = audioOutput.sendAudio(audioData, utteranceIdx);
                if (!accepted) {
                    if (isCancelled.get()) return;
                    log.warn("[Pipeline] AUDIO_OVERFLOW sessionId={} utteranceIdx={}", sessionId, utteranceIdx);
                    isCancelled.set(true);
                    turnTtsProvider.cancel();
                    llmProvider.cancel();
                }
            }

            @Override
            public void onComplete() {
                if (isCancelled.get()) return;
                if (isTerminal.compareAndSet(false, true)) {
                    int bytesSent = audioBytesSentThisTurn.get();
                    if (bytesSent == 0) {
                        log.warn("[Pipeline] GREETING_TTS_SILENT sessionId={} utteranceIdx={}", sessionId, utteranceIdx);
                    }
                    enterListeningState();
                }
            }

            @Override
            public void onError(Throwable t) {
                if (isCancelled.get()) return;
                if (isTerminal.compareAndSet(false, true)) {
                    log.error("[Pipeline] GREETING_TTS_ERROR sessionId={}", sessionId, t);
                    enterListeningState();
                }
            }
        });

        turnTtsProvider.startStream(new TtsConfig(config.language(), config.voiceId(), config.ttsModel()));

        if (!config.language().toLowerCase().startsWith("en")) {
            log.info("[Pipeline] Translating greeting to language={} sessionId={}", config.language(), sessionId);
            if (conversationContext != null) {
                conversationContext.beginAssistantTurn(turnId);
            }
            List<ChatMessage> msgs = new java.util.ArrayList<>();
            String langName = config.language();
            if (langName.startsWith("hi")) langName = "Hindi";
            else if (langName.startsWith("ta")) langName = "Tamil";
            else if (langName.startsWith("bn")) langName = "Bengali";
            
            msgs.add(new ChatMessage("system", "You are a translation assistant. Translate the following greeting to " + langName + ". Output ONLY the raw translated text. Do not include markdown, backticks, quotes, or conversational filler like 'Here is the translation'."));
            msgs.add(new ChatMessage("user", greeting));
            
            llmProvider.setListener(new StreamingLlmProvider.LlmListener() {
                private boolean hasStarted = false;
                @Override
                public void onToken(String token) {
                    if (turnController.isActive() && utteranceCounter.get() == utteranceIdx) {
                        hasStarted = true;
                        if (conversationContext != null) {
                            conversationContext.appendAssistantText(token);
                        }
                        turnTtsProvider.streamText(token);
                    }
                }
                @Override
                public void onComplete() {
                    if (utteranceCounter.get() != utteranceIdx) return;
                    if (!hasStarted && conversationContext != null) {
                        conversationContext.appendAssistantText(greeting); // Fallback if empty
                    }
                    if (conversationContext != null) {
                        conversationContext.completeAssistantTurn();
                    }
                    turnTtsProvider.flush();
                }
                @Override
                public void onError(Throwable t) {
                    if (utteranceCounter.get() != utteranceIdx) return;
                    log.error("[Pipeline] LLM_GREETING_ERROR sessionId={}", sessionId, t);
                    if (!hasStarted) {
                        if (conversationContext != null) {
                            conversationContext.appendAssistantText(greeting);
                            conversationContext.completeAssistantTurn();
                        }
                        turnTtsProvider.streamText(greeting);
                    } else if (conversationContext != null) {
                        conversationContext.completeAssistantTurn();
                    }
                    turnTtsProvider.flush();
                }
            });
            llmProvider.streamChat(msgs, new LlmConfig(config.llmModel(), 0.0, "",
                    LlmConfig.Kind.GREETING, sessionId, turnId));
        } else {
            if (conversationContext != null) {
                conversationContext.beginAssistantTurn(turnId);
                conversationContext.appendAssistantText(greeting);
                conversationContext.completeAssistantTurn();
            }
            turnTtsProvider.streamText(greeting);
            turnTtsProvider.flush();
        }
    }

    
    public void interrupt() {
        isClosed.set(true);
        VoiceTurnMetricsCollector collector = activeTurnCollector.get();
        if (collector != null && !collector.isFinalized()) {
            VoiceMetricsRecord rec = collector.cancel("INTERRUPTED");
            finalizeAndRecord(collector, rec);
        }
        cancelSilenceTimer();
        silenceExecutor.shutdownNow();
        turnController.cancelTurn();
        llmProvider.cancel();
        if (conversationContext != null) {
            conversationContext.cancelAssistantTurn();
        }
        if (activeTtsCanceller != null) {
            activeTtsCanceller.run();
            activeTtsCanceller = null;
        }
        if (sttProvider != null) {
            sttProvider.stopStream();
        }
        reconnectExecutor.shutdownNow();
    }
    
    public StreamingSttProvider getSttProvider() {
        return sttProvider;
    }

    public boolean hasFatalSttFailure() {
        return sttFatalFailure.get();
    }

    private synchronized void cancelSilenceTimer() {
        if (currentSilenceTask != null) {
            log.info("[SILENCE_TRACE] EVENT=TIMER_CANCEL sessionId={} ts={}", sessionId, System.currentTimeMillis());
            currentSilenceTask.cancel(false);
            currentSilenceTask = null;
        }
    }

    private synchronized void enterListeningState() {
        if (isClosed.get()) return;
        isListening.set(true);
        cancelSilenceTimer();
        if (silenceConfig != null) {
            log.info("[SILENCE_TRACE] EVENT=TIMER_START threshold={} sessionId={} ts={}", silenceConfig.getFirstPromptMs(), sessionId, System.currentTimeMillis());
            currentSilenceTask = silenceExecutor.schedule(this::onFirstSilenceTimeout, silenceConfig.getFirstPromptMs(), TimeUnit.MILLISECONDS);
        }
    }

    private void exitListeningState() {
        isListening.set(false);
        cancelSilenceTimer();
    }

    private void onFirstSilenceTimeout() {
        if (!isListening.get() || isClosed.get()) return;
        log.info("[SILENCE_TRACE] EVENT=FIRST_PROMPT sessionId={} ts={}", sessionId, System.currentTimeMillis());
        
        // Use TTS directly to play the prompt.
        // We act like a small system-generated turn without invoking the LLM.
        int utteranceIdx = utteranceCounter.incrementAndGet();
        String asstTurnId = "silence-prompt-" + utteranceIdx;
        
        turnController.startTurn();
        final StreamingTtsProvider turnTtsProvider = ttsProviderFactory.getObject();
        ttsProvider = turnTtsProvider;
        AtomicBoolean isCancelled = new AtomicBoolean(false);
        
        activeTtsCanceller = () -> {
            isCancelled.set(true);
            turnTtsProvider.cancel();
        };

        turnTtsProvider.setListener(new StreamingTtsProvider.TtsListener() {
            @Override
            public void onAudioChunk(byte[] audioData) {
                if (isCancelled.get()) return;
                boolean accepted = audioOutput.sendAudio(audioData, utteranceIdx);
                if (!accepted) {
                    if (isCancelled.get()) return;
                    log.warn("[Pipeline] AUDIO_OVERFLOW sessionId={} utteranceIdx={}", sessionId, utteranceIdx);
                    isCancelled.set(true);
                    turnTtsProvider.cancel();
                }
            }
            @Override
            public void onComplete() {
                if (isCancelled.get()) return;
                log.info("[Pipeline] SILENCE_PROMPT_COMPLETE sessionId={}", sessionId);
                // after prompt plays, start second timeout
                startSecondSilenceTimer();
            }
            @Override
            public void onError(Throwable t) {
                if (isCancelled.get()) return;
                log.error("[Pipeline] SILENCE_PROMPT_ERROR sessionId={}", sessionId, t);
                startSecondSilenceTimer();
            }
        });
        
        turnTtsProvider.startStream(new TtsConfig(config.language(), config.voiceId(), config.ttsModel()));
        turnTtsProvider.streamText(silenceConfig.getPrompt(config.language(), firstPromptCounter.getAndIncrement()));
        turnTtsProvider.flush();
    }

    private synchronized void startSecondSilenceTimer() {
        if (!isListening.get() || isClosed.get()) return;
        cancelSilenceTimer();
        if (silenceConfig != null) {
            log.info("[SILENCE_TRACE] EVENT=TIMER_START threshold={} sessionId={} phase=second ts={}", silenceConfig.getDisconnectMs(), sessionId, System.currentTimeMillis());
            currentSilenceTask = silenceExecutor.schedule(this::onSecondSilenceTimeout, silenceConfig.getDisconnectMs(), TimeUnit.MILLISECONDS);
        }
    }

    private void onSecondSilenceTimeout() {
        if (!isListening.get() || isClosed.get()) return;
        log.info("[SILENCE_TRACE] EVENT=SECOND_TIMEOUT sessionId={} ts={}", sessionId, System.currentTimeMillis());
        log.info("[SILENCE_TRACE] EVENT=CLOSING language={} sessionId={} ts={}", config.language(), sessionId, System.currentTimeMillis());
        
        if (!closingState.compareAndSet(ClosingState.NONE, ClosingState.CLOSING_TTS)) {
            return;
        }
        long currentGen = closingGeneration.incrementAndGet();

        // Play closing prompt then disconnect
        int utteranceIdx = utteranceCounter.incrementAndGet();
        turnController.startTurn();
        final StreamingTtsProvider turnTtsProvider = ttsProviderFactory.getObject();
        ttsProvider = turnTtsProvider;
        AtomicBoolean isCancelled = new AtomicBoolean(false);
        
        activeTtsCanceller = () -> {
            isCancelled.set(true);
            turnTtsProvider.cancel();
        };

        turnTtsProvider.setListener(new StreamingTtsProvider.TtsListener() {
            @Override
            public void onAudioChunk(byte[] audioData) {
                if (isCancelled.get()) return;
                boolean accepted = audioOutput.sendAudio(audioData, utteranceIdx);
                if (!accepted) {
                    if (isCancelled.get()) return;
                    log.warn("[Pipeline] AUDIO_OVERFLOW sessionId={} utteranceIdx={}", sessionId, utteranceIdx);
                    isCancelled.set(true);
                    turnTtsProvider.cancel();
                }
            }
            @Override
            public void onComplete() {
                if (isCancelled.get() || closingGeneration.get() != currentGen) return;
                beginClosingAudioDrain(currentGen, isCancelled);
            }
            @Override
            public void onError(Throwable t) {
                if (isCancelled.get()) return;
                terminateSession("USER_SILENCE_ERROR");
            }
        });
        
        turnTtsProvider.startStream(new TtsConfig(config.language(), config.voiceId(), config.ttsModel()));
        turnTtsProvider.streamText(silenceConfig.getClosingPrompt(config.language(), closingPromptCounter.getAndIncrement()));
        turnTtsProvider.flush();
    }

    private void beginClosingAudioDrain(long currentGen, AtomicBoolean isCancelled) {
        log.info("[SILENCE_TRACE] EVENT=CLOSING_TTS_COMPLETE sessionId={} ts={}", sessionId, System.currentTimeMillis());
        closingState.set(ClosingState.CLOSING_AUDIO_DRAIN);
        
        audioOutput.awaitAudioQueueDrained().thenRun(() -> {
            if (isCancelled.get() || closingGeneration.get() != currentGen) return;
            log.info("[SILENCE_TRACE] EVENT=CLOSING_AUDIO_DRAINED sessionId={} ts={}", sessionId, System.currentTimeMillis());
            closingState.set(ClosingState.CLOSING_PLAYBACK);
            log.info("[CONTROL_TRACE] ABOUT TO SEND closing_audio_complete sessionId={} thread={}", sessionId, Thread.currentThread().getName());
            audioOutput.sendControlMessage("{\"event\": \"closing_audio_complete\"}");
            log.info("[CONTROL_TRACE] AFTER SEND closing_audio_complete sessionId={} thread={}", sessionId, Thread.currentThread().getName());
            
            silenceExecutor.schedule(() -> {
                if (closingGeneration.get() == currentGen && closingState.get() != ClosingState.TERMINATED) {
                    log.warn("[SILENCE_TRACE] EVENT=CLOSING_PLAYBACK_TIMEOUT sessionId={} ts={}", sessionId, System.currentTimeMillis());
                    terminateSession("USER_SILENCE_TIMEOUT");
                }
            }, 10000, TimeUnit.MILLISECONDS);
        }).exceptionally(ex -> {
            log.error("[SILENCE_TRACE] EVENT=CLOSING_AUDIO_DRAIN_FAILED sessionId={} error={}", sessionId, ex.getMessage());
            terminateSession("AUDIO_DRAIN_FAILED");
            return null;
        });
    }

    IntentClass classifyIntent(String text) {
        if (text == null) return IntentClass.CONTINUE_CONVERSATION;
        String lower = text.toLowerCase().trim();
        String cleaned = lower.replaceAll("[^\\p{L}\\p{M}\\s']", "");
        
        boolean explicitClose = cleaned.matches(".*\\b(disconnect|hang up|end( the)? call|call kaat|phone kaat|call cut|phone rakh)\\b.*")
            || cleaned.matches(".*(कॉल काट|फ़ोन रख|फोन रख|डिसकनेक्ट).*");

        boolean lexicalFollowUp = cleaned.matches(".*\\b(one more|another|but|what|where|when|why|who|how|can you|could you|ek aur|lekin|par|kya|kahan|kab|kyun|kaun|kaise|actually)\\b.*")
            || cleaned.matches(".*(एक और|लेकिन|पर|क्या|कहाँ|कब|क्यों|कौन|कैसे|पूछना).*");

        boolean hasFollowUp = lexicalFollowUp || text.contains("?");

        if (explicitClose) {
            if (lexicalFollowUp && (cleaned.matches(".*\\b(how|kaise)\\b.*") || cleaned.matches(".*कैसे.*"))) {
                return IntentClass.CONTINUE_CONVERSATION;
            }
            return IntentClass.END_CONVERSATION;
        }

        boolean explicitCancel = cleaned.matches(".*\\b(cancel that|never mind|nevermind|nvm|ignore that|forget it|forget that|rephrase|restart)\\b.*")
            || cleaned.matches(".*(रहने दो|छोड़ो).*");

        boolean politeClose = cleaned.matches(".*\\b(that'?s (all|it|everything)( i needed)?|goodbye|bye\\s*bye|bye|have a good day|bas itna hi|aur kuch nahi( chahiye)?|kaam ho gaya|ab jaana hai|jaana hai|i'?m done( here)?|i don'?t need anything else|nothing else( needed)?|no more questions|no thanks|no thank you|nhi dhanyawad|nahi dhanyawad|nai dhanyawad)\\b.*")
            || cleaned.matches(".*(अलविदा|बस इतना ही|और कुछ नहीं|काम हो गया|अब जाना है|बाय|नहीं धन्यवाद|नही धन्यवाद|नहीं चाहिए|नही चाहिए).*");

        boolean hasThankYou = cleaned.matches(".*\\b(thank you|thanks|dhanyavaad|shukriya|thanks a lot)\\b.*") 
            || cleaned.matches(".*(धन्यवाद|शुक्रिया).*");

        if (politeClose) {
            if (lexicalFollowUp) {
                return IntentClass.CONTINUE_CONVERSATION;
            }
            return IntentClass.END_CONVERSATION;
        }

        if (hasFollowUp) {
            return IntentClass.CONTINUE_CONVERSATION;
        }
        
        if (explicitCancel && hasThankYou) {
            return IntentClass.END_CONVERSATION;
        }
        
        if (explicitCancel) {
            return IntentClass.UNCERTAIN; // let the LLM decide if it's cancel or end
        }

        // Standalone thank you, with no explicit close or follow up, must just continue the conversation
        // The LLM fallback was previously incorrectly returning END_CONVERSATION
        if (hasThankYou) {
            return IntentClass.CONTINUE_CONVERSATION;
        }

        return IntentClass.CONTINUE_CONVERSATION;
    }

    public void terminateSession(String reason) {
        if (isClosed.compareAndSet(false, true)) {
            closingState.set(ClosingState.TERMINATED);
            closingGeneration.incrementAndGet();
            log.info("[SESSION] TERMINATING reason={} sessionId={} ts={}", reason, sessionId, System.currentTimeMillis());
            
            VoiceTurnMetricsCollector collector = activeTurnCollector.get();
            if (collector != null && !collector.isFinalized()) {
                if ("USER_SILENCE".equals(reason) || "CLOSING_FLOW".equals(reason)) {
                    collector.setSessionClosed(true);
                    VoiceMetricsRecord rec = collector.completeSuccess();
                    finalizeAndRecord(collector, rec);
                } else {
                    VoiceMetricsRecord rec = collector.cancel(reason);
                    finalizeAndRecord(collector, rec);
                }
            }

            audioOutput.sendControlMessage("{\"event\": \"close_session\"}");
            
            cancelSilenceTimer();
            silenceExecutor.shutdownNow();
            reconnectExecutor.shutdownNow();
            turnController.cancelTurn();
            llmProvider.cancel();
            if (conversationContext != null) {
                conversationContext.cancelAssistantTurn();
            }
            if (activeTtsCanceller != null) {
                activeTtsCanceller.run();
                activeTtsCanceller = null;
            }
            if (sttProvider != null) {
                sttProvider.stopStream();
            }
            audioOutput.clearAudioQueue(utteranceCounter.get());
            audioOutput.closeSession();
            log.info("[SESSION] TERMINATED sessionId={} ts={}", sessionId, System.currentTimeMillis());
        }
    }

    public void onBrowserPlaybackStarted(int generation) {
        VoiceTurnMetricsCollector collector = activeTurnCollector.get();
        if (collector != null && !collector.isFinalized()) {
            collector.recordFirstAssistantAudioPlayed();
            log.info("[Pipeline] BROWSER_PLAYBACK_STARTED sessionId={} generation={}", sessionId, generation);
        }
    }

    public void onBrowserPlaybackCompleted(int generation) {
        VoiceTurnMetricsCollector collector = activeTurnCollector.get();
        if (collector != null && !collector.isFinalized() && collector.hasLlmCompleted()) {
            collector.recordPlaybackComplete();
            VoiceMetricsRecord rec = collector.completeSuccess();
            log.info("[Pipeline] BROWSER_PLAYBACK_COMPLETED sessionId={} generation={}", sessionId, generation);
            finalizeAndRecord(collector, rec);
        }
    }

    public void onSessionClosed() {
        VoiceTurnMetricsCollector collector = activeTurnCollector.get();
        if (collector != null && !collector.isFinalized()) {
            VoiceMetricsRecord rec = collector.cancel("SESSION_CLOSED");
            finalizeAndRecord(collector, rec);
        }
    }
}
