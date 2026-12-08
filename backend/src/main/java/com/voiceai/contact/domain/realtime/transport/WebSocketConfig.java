package com.voiceai.contact.domain.realtime.transport;

import com.voiceai.contact.hosting.PrivateAccessSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final VoiceWebSocketHandler voiceWebSocketHandler;
    private final String allowedOrigins;
    private final boolean restricted;
    private final boolean render;

    public WebSocketConfig(
            VoiceWebSocketHandler voiceWebSocketHandler,
            @Value("${websocket.allowed.origins:http://localhost:5173,http://localhost:8080,http://localhost:8082,http://127.0.0.1:8080}") String allowedOrigins,
            org.springframework.core.env.Environment environment) {
        this.voiceWebSocketHandler = voiceWebSocketHandler;
        this.allowedOrigins = allowedOrigins;
        this.restricted = environment.matchesProfiles("restricted");
        this.render = environment.matchesProfiles("render");
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        String[] origins = allowedOrigins.split(",");
        var handler = registry.addHandler(voiceWebSocketHandler, "/ws/voice").setAllowedOrigins(origins);
        if (render) {
            handler.addInterceptors(new HandshakeInterceptor() {
                @Override
                public boolean beforeHandshake(org.springframework.http.server.ServerHttpRequest request,
                                               org.springframework.http.server.ServerHttpResponse response,
                                               org.springframework.web.socket.WebSocketHandler wsHandler,
                                               java.util.Map<String, Object> attributes) {
                    if (request instanceof ServletServerHttpRequest servletRequest
                            && servletRequest.getServletRequest().getAttribute(PrivateAccessSession.ATTRIBUTE)
                            instanceof PrivateAccessSession access && access.isActive()) {
                        attributes.put(PrivateAccessSession.ATTRIBUTE, access);
                        return true;
                    }
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }

                @Override
                public void afterHandshake(org.springframework.http.server.ServerHttpRequest request,
                                           org.springframework.http.server.ServerHttpResponse response,
                                           org.springframework.web.socket.WebSocketHandler wsHandler,
                                           Exception exception) {
                }
            });
        }
        if (restricted) {
            handler.addInterceptors(new org.springframework.web.socket.server.support.OriginHandshakeInterceptor(java.util.List.of(origins)) {
                @Override
                public boolean beforeHandshake(org.springframework.http.server.ServerHttpRequest request,
                                               org.springframework.http.server.ServerHttpResponse response,
                                               org.springframework.web.socket.WebSocketHandler wsHandler,
                                               java.util.Map<String, Object> attributes) throws Exception {
                    if (!java.util.List.of(allowedOrigins).equals(request.getHeaders().get("Origin"))) {
                        response.setStatusCode(org.springframework.http.HttpStatus.FORBIDDEN);
                        return false;
                    }
                    return super.beforeHandshake(request, response, wsHandler, attributes);
                }
            });
        }
    }
}
