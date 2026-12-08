package com.voiceai.contact.hosting;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A browser login shared by authenticated HTTP requests and their WebSockets. */
public final class PrivateAccessSession {
    public static final String ATTRIBUTE = PrivateAccessSession.class.getName();

    private final long expiresAt;
    private final Set<Runnable> closeListeners = new HashSet<>();
    private boolean revoked;

    PrivateAccessSession(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public synchronized boolean isActive() {
        return !revoked && System.nanoTime() - expiresAt < 0;
    }

    public synchronized boolean onRevoke(Runnable listener) {
        if (!isActive()) return false;
        closeListeners.add(listener);
        return true;
    }

    public synchronized void removeListener(Runnable listener) {
        closeListeners.remove(listener);
    }

    void revoke() {
        List<Runnable> listeners;
        synchronized (this) {
            revoked = true;
            listeners = new ArrayList<>(closeListeners);
            closeListeners.clear();
        }
        for (Runnable listener : listeners) {
            listener.run();
        }
    }
}
