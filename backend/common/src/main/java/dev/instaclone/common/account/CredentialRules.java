package dev.instaclone.common.account;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Username, email and password rules from the user-auth spec. Usernames and emails are normalized
 * to lowercase before validation, so uniqueness is case-insensitive.
 */
public final class CredentialRules {

    public static final int USERNAME_MIN = 3;
    public static final int USERNAME_MAX = 30;
    public static final int EMAIL_MAX = 254;
    public static final int PASSWORD_MIN = 8;
    public static final int PASSWORD_MAX = 128;

    private static final Pattern USERNAME_CHARS = Pattern.compile("[a-z0-9._]+");

    /** Route names and staff-like names a user must not be able to take. */
    private static final Set<String> RESERVED_USERNAMES = Set.of(
            "about", "accounts", "admin", "administrator", "api", "app", "create", "direct", "edit",
            "explore", "feed", "help", "home", "insta", "instagram", "login", "logout", "me", "meta",
            "moderator", "new", "p", "post", "posts", "root", "search", "security", "settings", "signin",
            "signup", "staff", "static", "status", "support", "system");

    private static final Set<String> COMMON_PASSWORDS = loadCommonPasswords();

    private CredentialRules() {
    }

    public static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    public static String normalizeEmail(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** Validates an already normalized username. */
    public static Optional<FieldError> checkUsername(String username) {
        if (username.length() < USERNAME_MIN || username.length() > USERNAME_MAX) {
            return error("username", "Username must be %d to %d characters long".formatted(USERNAME_MIN, USERNAME_MAX));
        }
        if (!USERNAME_CHARS.matcher(username).matches()) {
            return error("username", "Username can only contain letters, numbers, periods and underscores");
        }
        if (username.startsWith(".") || username.endsWith(".") || username.contains("..")) {
            return error("username", "Username cannot start or end with a period or contain two periods in a row");
        }
        if (RESERVED_USERNAMES.contains(username)) {
            return error("username", "This username is not available");
        }
        return Optional.empty();
    }

    /**
     * Whether a normalized username could belong to an account at all (length and characters),
     * so lookups of impossible names can be answered without a query. Reserved names count as
     * well-formed: whether they exist is the database's answer.
     */
    public static boolean isWellFormedUsername(String username) {
        return username.length() >= USERNAME_MIN
                && username.length() <= USERNAME_MAX
                && USERNAME_CHARS.matcher(username).matches();
    }

    /** Validates an already normalized email. */
    public static Optional<FieldError> checkEmail(String email) {
        int at = email.indexOf('@');
        boolean valid = email.length() <= EMAIL_MAX
                && at > 0
                && at == email.lastIndexOf('@')
                && email.substring(at + 1).contains(".")
                && !email.endsWith(".")
                && email.chars().noneMatch(Character::isWhitespace);
        return valid ? Optional.empty() : error("email", "Enter a valid email address");
    }

    /** Validates a password against the normalized username and email it would belong to. */
    public static Optional<FieldError> checkPassword(String password, String username, String email) {
        int length = password == null ? 0 : password.codePointCount(0, password.length());
        if (length < PASSWORD_MIN) {
            return error("password", "Password must be at least %d characters long".formatted(PASSWORD_MIN));
        }
        if (length > PASSWORD_MAX) {
            return error("password", "Password must be at most %d characters long".formatted(PASSWORD_MAX));
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (lower.equals(username) || lower.equals(email)) {
            return error("password", "Password cannot be the same as your username or email");
        }
        if (COMMON_PASSWORDS.contains(lower)) {
            return error("password", "This password is too common. Choose a less predictable one");
        }
        return Optional.empty();
    }

    /** All sign-up field errors at once, so a form can show every problem in one round trip. */
    public static List<FieldError> checkSignup(String username, String email, String password) {
        List<FieldError> errors = new ArrayList<>(3);
        checkEmail(email).ifPresent(errors::add);
        checkUsername(username).ifPresent(errors::add);
        checkPassword(password, username, email).ifPresent(errors::add);
        return errors;
    }

    private static Optional<FieldError> error(String field, String message) {
        return Optional.of(new FieldError(field, message));
    }

    /** 10,000 most common passwords of 8+ characters, lowercased (SecLists, MIT). */
    private static Set<String> loadCommonPasswords() {
        try (InputStream in = CredentialRules.class.getResourceAsStream("/auth/common-passwords.txt")) {
            if (in == null) {
                throw new IllegalStateException("Missing resource auth/common-passwords.txt");
            }
            Set<String> passwords = new HashSet<>(16_384);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                reader.lines().filter(line -> !line.isBlank()).forEach(passwords::add);
            }
            return Set.copyOf(passwords);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
