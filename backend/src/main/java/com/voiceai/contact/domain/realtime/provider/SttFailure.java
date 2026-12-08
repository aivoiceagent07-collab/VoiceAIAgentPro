package com.voiceai.contact.domain.realtime.provider;

import java.net.http.WebSocketHandshakeException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletionException;

public final class SttFailure extends RuntimeException {
    private static final Set<String> TRANSIENT = Set.of("inactivity_timeout", "timeout", "rate_limit",
            "rate_limit_exceeded", "temporary_unavailable", "server_error", "service_unavailable", "internal_error");

    private final boolean retryable;
    private final int status;

    public SttFailure(boolean retryable, int status) {
        super(retryable ? "Speech recognition temporarily unavailable" : "Speech recognition rejected the connection");
        this.retryable = retryable;
        this.status = status;
    }

    public boolean retryable() { return retryable; }
    public int status() { return status; }

    public static SttFailure providerEvent(String code, int status, boolean fatal) {
        String category = code.toLowerCase(Locale.ROOT);
        boolean permanent = category.contains("quota") || category.contains("credit")
                || category.contains("auth") || category.contains("permission") || category.contains("invalid")
                || category.contains("unsupported") || category.contains("forbidden");
        boolean canRetry = !fatal && !permanent && (status > 0 ? transientStatus(status) : TRANSIENT.contains(category));
        return new SttFailure(canRetry, status);
    }

    public static SttFailure transport(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause instanceof SttFailure failure) return failure;
        if (cause instanceof WebSocketHandshakeException handshake) {
            int status = handshake.getResponse().statusCode();
            return new SttFailure(transientStatus(status), status);
        }
        return new SttFailure(!(cause instanceof IllegalArgumentException
                || cause instanceof javax.net.ssl.SSLException), 0);
    }

    private static boolean transientStatus(int status) {
        return status == 408 || status == 429 || status >= 500 && status <= 599;
    }
}
