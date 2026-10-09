package com.voiceai.contact.domain.realtime.runtime;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

public class TurnControllerTest {

    @Test
    public void testConcurrentReadWrite() throws InterruptedException {
        TurnController turnController = new TurnController();
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch readLatch = new CountDownLatch(1);
        AtomicBoolean threadObservedState = new AtomicBoolean(false);

        Thread writer = new Thread(() -> {
            try {
                startLatch.await();
                turnController.startTurn();
                readLatch.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        Thread reader = new Thread(() -> {
            try {
                startLatch.await();
                readLatch.await();
                threadObservedState.set(turnController.isActive());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        writer.start();
        reader.start();

        startLatch.countDown();

        writer.join();
        reader.join();

        assertTrue(threadObservedState.get(), "Reader thread should observe the active state");
    }
    
    @Test
    public void testCancellationVisibility() throws InterruptedException {
        TurnController turnController = new TurnController();
        turnController.startTurn();
        
        CountDownLatch cancelLatch = new CountDownLatch(1);
        AtomicBoolean readerSawCancelled = new AtomicBoolean(false);

        Thread canceller = new Thread(() -> {
            turnController.cancelTurn();
            cancelLatch.countDown();
        });

        Thread reader = new Thread(() -> {
            try {
                cancelLatch.await();
                readerSawCancelled.set(!turnController.isActive());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        reader.start();
        canceller.start();
        
        reader.join();
        canceller.join();

        assertTrue(readerSawCancelled.get(), "Reader thread should observe that the turn is cancelled");
    }
}
