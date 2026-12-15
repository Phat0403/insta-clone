package dev.instaclone.api.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.api.ApiIntegrationTest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Behind Caddy (a private-network proxy, like localhost here) the API uses the client address from
 * X-Forwarded-For, which Caddy sets from Cloudflare's CF-Connecting-IP. Observed through the
 * per-address signup rate-limit counter, whose key contains the address the API saw.
 */
class ForwardedClientIpIT extends ApiIntegrationTest {

    @Autowired
    StringRedisTemplate redis;

    @Test
    void clientAddressComesFromXForwardedForSentByTheTrustedProxy() {
        String username = uniqueUsername();

        HttpResponse<String> response = post("/api/v1/auth/signup",
                Map.of("username", username, "email", username + "@example.com", "password", PASSWORD),
                "X-Forwarded-For", "203.0.113.7");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        Set<String> counters = redis.keys("rl:signup-ip:203.0.113.7:*");
        assertThat(counters).hasSize(1);
        assertThat(redis.opsForValue().get(counters.iterator().next())).isNotNull();
    }
}
