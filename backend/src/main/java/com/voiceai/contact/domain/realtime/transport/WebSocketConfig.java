package com.voiceai.contact.domain.realtime.transport;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final VoiceWebSocketHandler voiceWebSocketHandler;
    private final String allowedOrigins;

    public WebSocketConfig(
            VoiceWebSocketHandler voiceWebSocketHandler,
            @Value("${websocket.allowed.origins:http://localhost:5173,http://localhost:8080,http://localhost:8082}") String allowedOrigins) {
        this.voiceWebSocketHandler = voiceWebSocketHandler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        String[] origins = allowedOrigins.split(",");
        registry.addHandler(voiceWebSocketHandler, "/ws/voice")
                .setAllowedOrigins(origins); 
    }
}
