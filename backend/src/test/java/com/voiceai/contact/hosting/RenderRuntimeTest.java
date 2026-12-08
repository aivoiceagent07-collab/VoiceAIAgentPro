package com.voiceai.contact.hosting;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RenderRuntimeTest {
    private static final String DIRECT = "jdbc:postgresql://ep-fixture.example.test:5432/prototype";
    private static final String TLS = "?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory";

    @Test
    void requiresDirectPgJdbcUrlWithCertificateAndHostnameVerification() {
        assertTrue(RenderRuntime.validDatabaseUrl(DIRECT + TLS));
        assertFalse(RenderRuntime.validDatabaseUrl(DIRECT + TLS.replace("verify-full", "require")));
        assertFalse(RenderRuntime.validDatabaseUrl(DIRECT.replace("fixture.", "fixture-pooler.") + TLS));
        assertFalse(RenderRuntime.validDatabaseUrl(DIRECT + TLS + "&user=unexpected"));
        assertFalse(RenderRuntime.validDatabaseUrl(DIRECT + "&password=unexpected"));
        assertFalse(RenderRuntime.validDatabaseUrl(DIRECT.replace("ep-fixture", "user@ep-fixture") + TLS));
    }

    @Test
    void renderWithoutProtectionFailsBeforeStarting() {
        MockEnvironment environment = new MockEnvironment().withProperty("RENDER", "true");
        environment.setActiveProfiles("restricted");
        assertThrows(IllegalStateException.class, () -> RenderRuntime.validate(environment));

        environment.setActiveProfiles("render", "restricted");
        assertThrows(IllegalStateException.class, () -> RenderRuntime.validate(environment));
    }

    @Test
    void expiredAccessCannotAttachAndRevocationOnlyNotifiesAttachedSocketsOnce() {
        var expired = new PrivateAccessSession(System.nanoTime());
        var active = new PrivateAccessSession(System.nanoTime() + 1_000_000_000L);
        Runnable attached = mock(Runnable.class);
        Runnable disconnected = mock(Runnable.class);
        assertFalse(expired.onRevoke(attached));
        assertTrue(active.onRevoke(attached));
        assertTrue(active.onRevoke(disconnected));
        active.removeListener(disconnected);
        active.revoke();
        active.revoke();
        assertFalse(active.isActive());
        verify(attached).run();
        verifyNoInteractions(disconnected);
    }
}
