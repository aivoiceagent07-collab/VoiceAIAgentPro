package com.voiceai.contact.domain.realtime.runtime;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class ConversationContextTest {

    @Test
    void testEmptyContext() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        assertTrue(ctx.getTurns().isEmpty());
        assertTrue(ctx.getMessagesForLlm().isEmpty());
    }

    @Test
    void testUserTurn() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "Hello");
        
        List<ConversationTurn> turns = ctx.getTurns();
        assertEquals(1, turns.size());
        assertEquals("USER", turns.get(0).getRole());
        assertEquals("Hello", turns.get(0).getText());
        
        List<ChatMessage> msgs = ctx.getMessagesForLlm();
        assertEquals(1, msgs.size());
        assertEquals("user", msgs.get(0).getRole());
    }

    @Test
    void testMultipleUserTurns() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "Hello");
        ctx.addUserTurn("t-2", "What can you do?");
        
        List<ConversationTurn> turns = ctx.getTurns();
        assertEquals(2, turns.size());
        assertEquals("Hello", turns.get(0).getText());
        assertEquals("What can you do?", turns.get(1).getText());
    }

    @Test
    void testAssistantTurn() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "Hello");
        ctx.beginAssistantTurn("a-1");
        ctx.appendAssistantText("Hi, ");
        ctx.appendAssistantText("how can I help?");
        ctx.completeAssistantTurn();
        
        List<ConversationTurn> turns = ctx.getTurns();
        assertEquals(2, turns.size());
        assertEquals("USER", turns.get(0).getRole());
        assertEquals("ASSISTANT", turns.get(1).getRole());
        assertEquals("Hi, how can I help?", turns.get(1).getText());
    }

    @Test
    void testStreamingAssistantAccumulation() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.beginAssistantTurn("a-1");
        ctx.appendAssistantText("Your");
        ctx.appendAssistantText(" appointment");
        ctx.appendAssistantText(" is");
        ctx.appendAssistantText(" tomorrow.");
        ctx.completeAssistantTurn();
        
        assertEquals(1, ctx.getTurns().size());
        assertEquals("Your appointment is tomorrow.", ctx.getTurns().get(0).getText());
    }

    @Test
    void testCancelledAssistantResponse() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "Hello");
        ctx.beginAssistantTurn("a-1");
        ctx.appendAssistantText("I am");
        ctx.cancelAssistantTurn();
        
        ctx.addUserTurn("t-2", "Stop");
        
        List<ConversationTurn> turns = ctx.getTurns();
        assertEquals(2, turns.size(), "Cancelled turn should be omitted");
        assertEquals("Hello", turns.get(0).getText());
        assertEquals("Stop", turns.get(1).getText());
    }

    @Test
    void testRepeatedIdenticalUserText() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "Hello");
        ctx.addUserTurn("t-2", "Hello");
        
        assertEquals(2, ctx.getTurns().size());
        assertEquals("Hello", ctx.getTurns().get(0).getText());
        assertEquals("Hello", ctx.getTurns().get(1).getText());
    }

    @Test
    void testOrderedLlmMessages() {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        ctx.addUserTurn("t-1", "What time do you open?");
        ctx.beginAssistantTurn("a-1");
        ctx.appendAssistantText("We open at 9 AM.");
        ctx.completeAssistantTurn();
        ctx.addUserTurn("t-2", "Are you open Sunday?");
        
        List<ChatMessage> msgs = ctx.getMessagesForLlm();
        assertEquals(3, msgs.size());
        assertEquals("user", msgs.get(0).getRole());
        assertEquals("What time do you open?", msgs.get(0).getContent());
        assertEquals("assistant", msgs.get(1).getRole());
        assertEquals("We open at 9 AM.", msgs.get(1).getContent());
        assertEquals("user", msgs.get(2).getRole());
        assertEquals("Are you open Sunday?", msgs.get(2).getContent());
    }

    @Test
    void testIsolatedContexts() {
        ConversationContext ctxA = new ConversationContext("s-A", "c-A");
        ConversationContext ctxB = new ConversationContext("s-B", "c-B");
        
        ctxA.addUserTurn("t-1", "Context A message");
        ctxB.addUserTurn("t-2", "Context B message");
        
        assertEquals(1, ctxA.getTurns().size());
        assertEquals("Context A message", ctxA.getTurns().get(0).getText());
        
        assertEquals(1, ctxB.getTurns().size());
        assertEquals("Context B message", ctxB.getTurns().get(0).getText());
    }

    @Test
    void testConcurrency() throws InterruptedException {
        ConversationContext ctx = new ConversationContext("s-1", "c-1");
        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        
        for (int i = 0; i < threadCount; i++) {
            final int index = i;
            executor.submit(() -> {
                ctx.addUserTurn("t-" + index, "Message " + index);
                latch.countDown();
            });
        }
        
        latch.await();
        assertEquals(10, ctx.getTurns().size());
        executor.shutdown();
    }
}
