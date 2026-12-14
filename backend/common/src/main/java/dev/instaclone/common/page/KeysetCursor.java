package dev.instaclone.common.page;

import com.github.f4b6a3.tsid.Tsid;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Position in a list sorted by {@code (sortKey desc, id desc)}: the last row of the previous page.
 * Clients treat it as opaque; it is base64url of {@code v1:<sortKey>:<id>}, versioned so the
 * format can change without breaking cursors already handed out for a minute or two.
 *
 * <p>Every keyset list reuses this: follows sort by follow time in epoch microseconds, posts and
 * the feed by the post's TSID timestamp.
 */
public record KeysetCursor(long sortKey, long id) {

    private static final Pattern FORMAT = Pattern.compile("v1:(-?\\d{1,19}):(-?\\d{1,19})");

    /** For lists ordered by a TSID: the id's own timestamp is the sort key. */
    public static KeysetCursor ofTsid(long id) {
        return new KeysetCursor(Tsid.from(id).getUnixMilliseconds(), id);
    }

    public String encode() {
        String raw = "v1:" + sortKey + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.US_ASCII));
    }

    /** Null or blank means "first page". Anything not produced by {@link #encode()} is rejected. */
    public static KeysetCursor decodeOrNull(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII);
            Matcher matcher = FORMAT.matcher(raw);
            if (!matcher.matches()) {
                throw invalid();
            }
            return new KeysetCursor(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)));
        } catch (IllegalArgumentException e) {
            // Bad base64, or a number out of range.
            throw invalid();
        }
    }

    /**
     * Like {@link #decodeOrNull}, for lists ordered by TSID: the sort key must be the id's own
     * timestamp, as {@link #ofTsid} writes it, so a tampered or foreign cursor is rejected.
     */
    public static KeysetCursor decodeTsidOrNull(String cursor) {
        KeysetCursor decoded = decodeOrNull(cursor);
        if (decoded != null && decoded.sortKey() != Tsid.from(decoded.id()).getUnixMilliseconds()) {
            throw invalid();
        }
        return decoded;
    }

    private static InvalidPageException invalid() {
        return new InvalidPageException(InvalidPageException.Kind.CURSOR, "The cursor is not valid. Start from the first page.");
    }
}
