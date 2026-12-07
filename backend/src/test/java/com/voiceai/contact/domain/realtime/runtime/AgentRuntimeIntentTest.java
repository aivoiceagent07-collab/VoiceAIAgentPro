package com.voiceai.contact.domain.realtime.runtime;

import com.voiceai.contact.domain.realtime.provider.StreamingSttProvider;
import com.voiceai.contact.domain.realtime.provider.StreamingTtsProvider;
import com.voiceai.contact.domain.realtime.provider.fake.FakeLlmProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AgentRuntimeIntentTest {
    private AgentRuntime runtime;

    @BeforeEach
    void setUp() {
        ObjectProvider<StreamingSttProvider> sttProvider = new ObjectProvider<>() {
            @Override public StreamingSttProvider getObject() { return null; }
            @Override public StreamingSttProvider getObject(Object... args) { return null; }
            @Override public StreamingSttProvider getIfAvailable() { return null; }
            @Override public StreamingSttProvider getIfUnique() { return null; }
        };
        ObjectProvider<StreamingTtsProvider> ttsProvider = new ObjectProvider<>() {
            @Override public StreamingTtsProvider getObject() { return null; }
            @Override public StreamingTtsProvider getObject(Object... args) { return null; }
            @Override public StreamingTtsProvider getIfAvailable() { return null; }
            @Override public StreamingTtsProvider getIfUnique() { return null; }
        };
        runtime = new AgentRuntime(sttProvider, new FakeLlmProvider(), ttsProvider, new TurnController(), new ConversationSilenceConfig());
    }

    @Test
    void testContinueConversation() {
        assertEquals(AgentRuntime.IntentClass.CONTINUE_CONVERSATION, runtime.classifyIntent("Thank you"));
        assertEquals(AgentRuntime.IntentClass.CONTINUE_CONVERSATION, runtime.classifyIntent("Thanks"));
        assertEquals(AgentRuntime.IntentClass.CONTINUE_CONVERSATION, runtime.classifyIntent("Thank you, that's helpful. One more question."));
    }

    @Test
    void testEndConversation() {
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("Nvm, thank you."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("Never mind, thank you."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("I don't need anything else."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("That's all I needed."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("I'm done, thank you."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("Goodbye."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("Disconnect the call."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("No, thank you."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("No thanks."));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("nhi dhanyawad"));
        assertEquals(AgentRuntime.IntentClass.END_CONVERSATION, runtime.classifyIntent("नहीं, धन्यवाद।"));
    }

    @Test
    void testCancelCurrentRequest() {
        assertEquals(AgentRuntime.IntentClass.UNCERTAIN, runtime.classifyIntent("Never mind that question."));
        assertEquals(AgentRuntime.IntentClass.UNCERTAIN, runtime.classifyIntent("Cancel that request."));
        assertEquals(AgentRuntime.IntentClass.UNCERTAIN, runtime.classifyIntent("Forget that question."));
    }
}
