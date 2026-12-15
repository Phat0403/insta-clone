package dev.instaclone.common.account;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Usernames for accounts created through an external provider (Google), derived from the email's
 * local part so they satisfy {@link CredentialRules#checkUsername}: {@code Ana.Dev+pics@gmail.com}
 * gives {@code ana.dev}, then {@code ana.dev1} … {@code ana.dev99} when that is taken.
 */
public final class DerivedUsernames {

    /** How many numbered alternatives follow the base name. */
    public static final int NUMBERED_CANDIDATES = 99;

    private static final String SHORT_PREFIX = "user_";

    private DerivedUsernames() {
    }

    /**
     * The preferred username for {@code email}: local part without {@code +tag}, lowercased,
     * accents removed, other characters outside {@code [a-z0-9._]} dropped, period runs collapsed,
     * leading and trailing periods removed, at most {@link CredentialRules#USERNAME_MAX} long.
     * Shorter than {@link CredentialRules#USERNAME_MIN} gets a {@code user_} prefix. Always
     * well-formed; it may still be reserved or taken.
     */
    public static String base(String email) {
        int at = email.indexOf('@');
        String local = at < 0 ? email : email.substring(0, at);
        int plus = local.indexOf('+');
        if (plus >= 0) {
            local = local.substring(0, plus);
        }
        String decomposed = Normalizer.normalize(local.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        StringBuilder name = new StringBuilder(Math.min(decomposed.length(), CredentialRules.USERNAME_MAX));
        for (int i = 0; i < decomposed.length() && name.length() < CredentialRules.USERNAME_MAX; i++) {
            char c = decomposed.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.';
            if (!allowed || (c == '.' && (name.isEmpty() || name.charAt(name.length() - 1) == '.'))) {
                continue;
            }
            name.append(c);
        }
        while (!name.isEmpty() && name.charAt(name.length() - 1) == '.') {
            name.setLength(name.length() - 1);
        }
        if (name.length() >= CredentialRules.USERNAME_MIN) {
            return name.toString();
        }
        return name.isEmpty() ? "user" : SHORT_PREFIX + name;
    }

    /** {@code base} followed by {@code number}, with the base cut so the result fits the maximum length. */
    public static String numbered(String base, int number) {
        String digits = Integer.toString(number);
        int keep = Math.min(base.length(), CredentialRules.USERNAME_MAX - digits.length());
        return base.substring(0, keep) + digits;
    }

    /**
     * Valid usernames to try in order: the base, then the base numbered 1 to
     * {@link #NUMBERED_CANDIDATES}; reserved names are left out.
     */
    public static List<String> candidates(String email) {
        String base = base(email);
        List<String> candidates = new ArrayList<>(NUMBERED_CANDIDATES + 1);
        if (CredentialRules.checkUsername(base).isEmpty()) {
            candidates.add(base);
        }
        for (int number = 1; number <= NUMBERED_CANDIDATES; number++) {
            String candidate = numbered(base, number);
            if (CredentialRules.checkUsername(candidate).isEmpty()) {
                candidates.add(candidate);
            }
        }
        return candidates;
    }
}
