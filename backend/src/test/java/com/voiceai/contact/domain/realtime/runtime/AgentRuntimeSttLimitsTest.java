package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.SttFailure;
import com.voiceai.contact.domain.realtime.provider.StreamingLlmProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentRuntimeSttLimitsTest {
    private AgentRuntime runtime;
    private final RealtimeAudioOutput output = mock(RealtimeAudioOutput.class);
    private final StreamingLlmProvider llm = mock(StreamingLlmProvider.class);

    @AfterEach
    void cleanup() {
        if (runtime != null) runtime.interrupt();
    }

    @Test
    void asyncFailuresSpendExactlyThreeRetriesAndReleaseRuntime() {
        var initial = new CompletableFuture<Void>();
        var first = provider(initial);
        var retry1 = provider(CompletableFuture.failedFuture(new SttFailure(true, 503)));
        var retry2 = provider(CompletableFuture.failedFuture(new SttFailure(true, 503)));
        var retry3 = provider(CompletableFuture.failedFuture(new SttFailure(true, 503)));
        start(first, retry1, retry2, retry3);
        verify(retry1, never()).connect(any());
        initial.completeExceptionally(new SttFailure(true, 503));
        verify(output, timeout(4500)).closeSession();
        for (var stt : List.of(first, retry1, retry2, retry3)) {
            verify(stt, times(1)).connect(any());
            verify(stt, atLeastOnce()).stopStream();
        }
        verify(output).sendError(eq("stt_retries_exhausted"), anyString());
        verify(llm).cancel();
    }

    @Test
    void fatalAsyncFailureNeverRetriesAndSendFailureDoesNotBlockTeardown() {
        var initial = new CompletableFuture<Void>();
        var first = provider(initial);
        var unused = provider(CompletableFuture.completedFuture(null));
        doThrow(new IllegalStateException("mock send failure")).when(output).sendError(anyString(), anyString());
        start(first, unused);
        initial.completeExceptionally(new SttFailure(false, 401));
        verify(output, timeout(1500)).closeSession();
        verify(first, atLeastOnce()).stopStream();
        verify(unused, never()).connect(any());
        verify(llm).cancel();
    }

    @Test
    void timeoutRetiresProviderAndLateCompletionCannotRestartIt() {
        var initial = new CompletableFuture<Void>();
        var first = provider(initial);
        var replacement = provider(CompletableFuture.completedFuture(null));
        start(first, replacement);
        verify(replacement, timeout(2200)).connect(any());
        initial.complete(null);
        verify(first, times(1)).connect(any());
        verify(first).stopStream();
        verify(output, never()).closeSession();
    }

    private StreamingSttProvider provider(CompletableFuture<Void> result) {
        var provider = mock(StreamingSttProvider.class);
        when(provider.connect(any())).thenReturn(result);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private void start(StreamingSttProvider first, StreamingSttProvider... replacements) {
        ObjectProvider<StreamingSttProvider> stt = mock(ObjectProvider.class);
        when(stt.getObject()).thenReturn(first, replacements);
        ObjectProvider<StreamingTtsProvider> tts = mock(ObjectProvider.class);
        var silence = new ConversationSilenceConfig();
        silence.setFirstPromptMs(30_000);
        runtime = new AgentRuntime(stt, llm, tts, new TurnController(), silence, null,
                new VoiceLimits(3, 1, 2, 600, 30));
        runtime.initialize("fixture", new AgentRuntimeConfig(UUID.randomUUID(), "en-IN",
                "stt", "tts", "voice", "llm", 0.7, "fixture", null, List.of()), output);
        runtime.startSession();
    }
}
