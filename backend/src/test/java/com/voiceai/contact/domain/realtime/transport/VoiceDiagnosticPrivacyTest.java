package com.voiceai.contact.domain.realtime.transport;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.*;

class VoiceDiagnosticPrivacyTest {
    @Test
    void transportPreservesTranscriptOnWireWithoutLoggingIt() throws Exception {
        String synthetic = "PRIVATE_TRANSCRIPT_FIXTURE_891";
        String event = "{\"event\":\"transcript\",\"text\":\"" + synthetic + "\"}";
        var socket = mock(WebSocketSession.class);
        when(socket.isOpen()).thenReturn(true);
        var runtime = new RealtimeSession(socket, "agent", null);
        Logger logger = (Logger) LoggerFactory.getLogger(RealtimeSession.class);
        var capture = new ListAppender<ILoggingEvent>();
        capture.start();
        logger.addAppender(capture);
        try {
            runtime.sendControlMessage(event);
            verify(socket).sendMessage(new TextMessage(event));
            assertFalse(capture.list.stream().anyMatch(row -> row.getFormattedMessage().contains(synthetic)));
        } finally {
            logger.detachAppender(capture);
            runtime.closeSession();
        }
    }
}
