package dev.instaclone.api.realtime;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.OptionalLong;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Single-use socket tickets. Browsers cannot set headers on a WebSocket handshake, and an access
 * token in a URL ends up in logs, so the client exchanges its bearer token for an opaque ticket
 * (256 random bits) that lives in Valkey for {@code app.realtime.ticket-ttl} and is deleted by the
 * first attempt to redeem it ({@code GETDEL}).
 */
@Service
public class RealtimeTicketService {

    private static final String KEY_PREFIX = "rt:ticket:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StringRedisTemplate redis;
    private final RealtimeProperties properties;

    public RealtimeTicketService(StringRedisTemplate redis, RealtimeProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Ticket issue(long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(KEY_PREFIX + ticket, Long.toString(userId), properties.ticketTtl());
        return new Ticket(ticket, properties.ticketTtl().toSeconds());
    }

    /** The ticket's user, once: a second attempt, an expired or an unknown ticket yields nothing. */
    public OptionalLong redeem(String ticket) {
        if (ticket == null || ticket.isBlank() || ticket.length() > 64) {
            return OptionalLong.empty();
        }
        String userId = redis.opsForValue().getAndDelete(KEY_PREFIX + ticket);
        return userId == null ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(userId));
    }

    public record Ticket(String ticket, long expiresIn) {
    }
}
