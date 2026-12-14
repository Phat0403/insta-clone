package dev.instaclone.api.media;

/** Object keys. Media bytes never change once uploaded, so a key can be cached forever. */
public final class MediaKeys {

    public static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    private MediaKeys() {
    }

    public static String original(long mediaId) {
        return "originals/" + mediaId;
    }
}
