package com.voiceai.contact.domain.realtime.runtime;

import java.util.concurrent.atomic.AtomicBoolean;

public class TurnController {
    
    private final AtomicBoolean active = new AtomicBoolean(false);
    
    public boolean isActive() {
        return active.get();
    }
    
    public void startTurn() {
        this.active.set(true);
    }
    
    public void cancelTurn() {
        this.active.set(false);
    }
}
