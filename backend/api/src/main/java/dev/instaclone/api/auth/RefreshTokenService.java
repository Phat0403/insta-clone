package dev.instaclone.api.auth;

import dev.instaclone.common.id.IdGenerator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opaque refresh tokens: 32 random bytes, base64url. Only SHA-256 hashes are stored; a fast hash is
 * enough because the input has 256 bits of entropy (unlike a password).
 *
 * <p>Every refresh rotates the token. Presenting an already used token means two parties hold it,
 * so the whole family (every token descended from the same login) is revoked.
 */
@Service
public class RefreshTokenService {

    private static final Logger securityLog = LoggerFactory.getLogger("security");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefreshTokenRepository tokens;
    private final IdGenerator ids;
    private final AuthProperties properties;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository tokens, IdGenerator ids, AuthProperties properties, Clock clock) {
        this.tokens = tokens;
        this.ids = ids;
        this.properties = properties;
        this.clock = clock;
    }

    /** Starts a new session family for a fresh login or sign-up and returns the raw token. */
    @Transactional
    public String startFamily(long userId) {
        return issue(userId, ids.next());
    }

    /**
     * Rotates {@code rawToken}. Returns the new raw token and its owner, or empty when the token is
     * unknown, expired, revoked or reused. A reuse revokes the family in this transaction, which
     * commits even though the caller answers 401.
     */
    @Transactional
    public Optional<Rotation> rotate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        Optional<RefreshToken> found = tokens.findForUpdate(hash(rawToken));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshToken token = found.get();
        Instant now = clock.instant();
        if (token.isRevoked() || token.isExpiredAt(now)) {
            return Optional.empty();
        }
        if (token.isUsed()) {
            int revoked = tokens.revokeFamily(token.getFamilyId(), now);
            securityLog.warn("auth.refresh_reuse user_id={} family_id={} revoked_tokens={}",
                    token.getUserId(), token.getFamilyId(), revoked);
            return Optional.empty();
        }
        token.markUsed(now);
        return Optional.of(new Rotation(token.getUserId(), issue(token.getUserId(), token.getFamilyId())));
    }

    /** Ends the session the token belongs to; unknown tokens are ignored. */
    @Transactional
    public void revokeFamilyOf(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        tokens.findByHash(hash(rawToken)).ifPresent(token -> tokens.revokeFamily(token.getFamilyId(), clock.instant()));
    }

    private String issue(long userId, long familyId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        tokens.save(new RefreshToken(ids.next(), userId, familyId, hash(raw), now, now.plus(properties.refreshTokenTtl())));
        return raw;
    }

    static byte[] hash(String rawToken) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record Rotation(long userId, String newRawToken) {
    }
}
