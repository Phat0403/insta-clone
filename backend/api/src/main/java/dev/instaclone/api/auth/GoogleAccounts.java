package dev.instaclone.api.auth;

import dev.instaclone.api.auth.GoogleIdTokenVerifier.GoogleIdentity;
import dev.instaclone.common.account.DerivedUsernames;
import dev.instaclone.common.account.ProfileText;
import dev.instaclone.common.id.IdGenerator;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds or creates the account for a verified Google identity: the linked account, else the
 * account with the same email (linked now), else a new passwordless account. Each attempt is one
 * transaction; a unique violation from a concurrent first sign-in (same Google account, email or
 * derived username) rolls it back and the next attempt sees the winner's rows.
 */
@Component
public class GoogleAccounts {

    static final String PROVIDER = "google";
    private static final int ATTEMPTS = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final IdGenerator ids;
    private final Clock clock;

    public GoogleAccounts(UserRepository users, JdbcClient jdbc, TransactionTemplate transactions, IdGenerator ids,
            Clock clock) {
        this.users = users;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
    }

    public User findOrCreate(GoogleIdentity identity) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> resolve(identity));
            } catch (DataIntegrityViolationException e) {
                if (attempt == ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    private User resolve(GoogleIdentity identity) {
        List<Long> linked = jdbc.sql("SELECT user_id FROM user_identities WHERE provider = ? AND subject = ?")
                .params(PROVIDER, identity.subject())
                .query(Long.class)
                .list();
        if (!linked.isEmpty()) {
            return users.findById(linked.getFirst()).orElseThrow();
        }
        Instant now = clock.instant();
        User user = users.findByEmail(identity.email()).orElseGet(() -> create(identity, now));
        jdbc.sql("INSERT INTO user_identities (provider, subject, user_id, email, created_at) VALUES (?, ?, ?, ?, ?)")
                .params(PROVIDER, identity.subject(), user.getId(), identity.email(), Timestamp.from(now))
                .update();
        return user;
    }

    private User create(GoogleIdentity identity, Instant now) {
        User user = new User(ids.next(), freeUsername(identity.email()), identity.email(), null, now);
        String displayName = ProfileText.fittedDisplayName(identity.name());
        if (displayName != null) {
            user.changeDisplayName(displayName, now);
        }
        return users.saveAndFlush(user);
    }

    /** The first free candidate (one query), else the base with a random number; a race still fails on the unique key. */
    private String freeUsername(String email) {
        List<String> candidates = DerivedUsernames.candidates(email);
        Set<String> taken = new HashSet<>(jdbc.sql("SELECT username FROM users WHERE username IN (:candidates)")
                .param("candidates", candidates)
                .query(String.class)
                .list());
        return candidates.stream()
                .filter(candidate -> !taken.contains(candidate))
                .findFirst()
                .orElseGet(() -> DerivedUsernames.numbered(DerivedUsernames.base(email), 100_000 + RANDOM.nextInt(900_000)));
    }
}
