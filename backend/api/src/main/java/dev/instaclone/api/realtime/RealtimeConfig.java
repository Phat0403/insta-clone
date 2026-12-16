package dev.instaclone.api.realtime;

import dev.instaclone.api.web.WebProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * Raw WebSocket (JSON frames, no STOMP) at {@code /api/v1/realtime}, for browsers on the
 * configured web origins only. Spring Security lets the handshake through unauthenticated; the
 * ticket is the authentication.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class RealtimeConfig implements WebSocketConfigurer {

    public static final String PATH = "/api/v1/realtime";

    private final RealtimeSocketHandler handler;
    private final TicketHandshakeInterceptor tickets;
    private final WebProperties web;

    public RealtimeConfig(RealtimeSocketHandler handler, TicketHandshakeInterceptor tickets, WebProperties web) {
        this.handler = handler;
        this.tickets = tickets;
        this.web = web;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, PATH)
                .addInterceptors(tickets)
                .setAllowedOrigins(web.allowedOrigins().toArray(String[]::new));
    }

    /** Client frames are tiny (typing, pong); anything larger closes the socket (1009). */
    @Bean
    ServletServerContainerFactoryBean createWebSocketContainer(RealtimeProperties properties) {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(properties.maxInboundFrameBytes());
        container.setMaxBinaryMessageBufferSize(properties.maxInboundFrameBytes());
        return container;
    }
}
