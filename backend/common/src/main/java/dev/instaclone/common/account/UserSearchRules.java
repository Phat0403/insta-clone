package dev.instaclone.common.account;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Username prefix search input. Normalized: stripped, one leading {@code @} removed, lowercased.
 * Shorter than 2 is an error; anything that cannot start a username (too long, a character outside
 * {@code [a-z0-9._]}) simply matches nobody, so the query alphabet is exactly the username alphabet
 * and no pattern escaping is ever needed.
 */
public final class UserSearchRules {

    public static final int MIN_LENGTH = 2;
    public static final int DEFAULT_LIMIT = 10;
    public static final int MAX_LIMIT = 20;

    private static final Pattern USERNAME_CHARS = Pattern.compile("[a-z0-9._]+");

    private UserSearchRules() {
    }

    public static String normalize(String raw) {
        String query = raw == null ? "" : raw.strip();
        if (query.startsWith("@")) {
            query = query.substring(1);
        }
        return query.toLowerCase(Locale.ROOT);
    }

    /** A 400 for queries too short to search; empty when the query is long enough. */
    public static Optional<FieldError> checkLength(String normalized) {
        return normalized.length() < MIN_LENGTH
                ? Optional.of(new FieldError("q", "Type at least %d characters".formatted(MIN_LENGTH)))
                : Optional.empty();
    }

    /** False when no username can start with this query, so the database need not be asked. */
    public static boolean canMatch(String normalized) {
        return normalized.length() <= CredentialRules.USERNAME_MAX && USERNAME_CHARS.matcher(normalized).matches();
    }

    /** Requested limit, default 10, or a 400 outside 1 to 20 (search results are a short list, not pages). */
    public static Optional<FieldError> checkLimit(Integer limit) {
        return limit != null && (limit < 1 || limit > MAX_LIMIT)
                ? Optional.of(new FieldError("limit", "Limit must be between 1 and %d".formatted(MAX_LIMIT)))
                : Optional.empty();
    }

    public static int limitOrDefault(Integer limit) {
        return limit == null ? DEFAULT_LIMIT : limit;
    }
}
