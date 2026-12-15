package dev.instaclone.common.account;

import java.text.Normalizer;
import java.util.Optional;

/**
 * Display name and bio rules from the user-profile spec: Unicode NFC, trimmed, length counted in
 * code points, no control characters (a bio may contain line breaks, stored as {@code \n}), and an
 * empty result is stored as null.
 */
public final class ProfileText {

    public static final int DISPLAY_NAME_MAX = 50;
    public static final int BIO_MAX = 150;

    private ProfileText() {
    }

    /** A normalized value (null when empty) or the field error explaining why it was rejected. */
    public record Result(String value, FieldError error) {

        public boolean isValid() {
            return error == null;
        }

        public Optional<FieldError> errorIfAny() {
            return Optional.ofNullable(error);
        }
    }

    public static Result displayName(String raw) {
        String value = normalize(raw, false);
        if (value != null && hasControlCharacters(value, false)) {
            return invalid("displayName", "Display name cannot contain line breaks or control characters");
        }
        if (value != null && length(value) > DISPLAY_NAME_MAX) {
            return invalid("displayName", "Display name must be at most %d characters".formatted(DISPLAY_NAME_MAX));
        }
        return new Result(value, null);
    }

    /**
     * A display name from a source we cannot send back to the user to fix (a provider's profile
     * name): normalized like {@link #displayName}, control characters dropped and cut to
     * {@link #DISPLAY_NAME_MAX} code points. Null when nothing is left.
     */
    public static String fittedDisplayName(String raw) {
        String value = normalize(raw, false);
        if (value == null) {
            return null;
        }
        StringBuilder fitted = new StringBuilder(value.length());
        value.codePoints()
                .filter(cp -> Character.getType(cp) != Character.CONTROL)
                .limit(DISPLAY_NAME_MAX)
                .forEach(fitted::appendCodePoint);
        return normalize(fitted.toString(), false);
    }

    public static Result bio(String raw) {
        String value = normalize(raw, true);
        if (value != null && hasControlCharacters(value, true)) {
            return invalid("bio", "Bio cannot contain control characters");
        }
        if (value != null && length(value) > BIO_MAX) {
            return invalid("bio", "Bio must be at most %d characters".formatted(BIO_MAX));
        }
        return new Result(value, null);
    }

    private static String normalize(String raw, boolean unifyLineBreaks) {
        if (raw == null) {
            return null;
        }
        String value = Normalizer.normalize(raw, Normalizer.Form.NFC);
        if (unifyLineBreaks) {
            value = value.replace("\r\n", "\n").replace('\r', '\n');
        }
        value = value.strip();
        return value.isEmpty() ? null : value;
    }

    private static boolean hasControlCharacters(String value, boolean allowNewline) {
        return value.codePoints()
                .anyMatch(cp -> Character.getType(cp) == Character.CONTROL && !(allowNewline && cp == '\n'));
    }

    private static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    private static Result invalid(String field, String message) {
        return new Result(null, new FieldError(field, message));
    }
}
