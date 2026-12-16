package dev.instaclone.api.realtime;

import java.util.Map;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Authenticates the socket handshake with the {@code ticket} query parameter (single use, see
 * {@link RealtimeTicketService}): 401 without a valid ticket, 503 if Valkey cannot be asked. The
 * Origin header was already checked against the web origins by CORS before this runs.
 */
@Component
public class TicketHandshakeInterceptor implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(TicketHandshakeInterceptor.class);

    private final RealtimeTicketService tickets;

    public TicketHandshakeInterceptor(RealtimeTicketService tickets) {
        this.tickets = tickets;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
            Map<String, Object> attributes) {
        String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("ticket");
        OptionalLong userId;
        try {
            userId = tickets.redeem(ticket);
        } catch (RuntimeException e) {
            log.warn("Could not redeem realtime ticket: {}", e.toString());
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }
        if (userId.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(RealtimeSocketHandler.USER_ATTRIBUTE, userId.getAsLong());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
            Exception exception) {
    }
}
