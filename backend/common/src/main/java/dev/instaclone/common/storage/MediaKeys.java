package dev.instaclone.common.storage;

/**
 * Object keys. Media bytes never change once uploaded, so a key can be cached forever. Everything
 * under {@code originals/} is publicly readable (bucket policy locally, CDN in the cloud).
 */
public final class MediaKeys {

    public static final String CACHE_CONTROL = "public, max-age=31536000, immutable";

    /**
     * Synthetic-dataset images shared by many media rows (content-addressed by a SHA-256 prefix).
     * Never deleted by media cleanup, because other rows still point at them.
     */
    public static final String POOL_PREFIX = "originals/pool/";

    private MediaKeys() {
    }

    /** Key of an image uploaded by a user: one object per media row. */
    public static String original(long mediaId) {
        return "originals/" + mediaId;
    }

    public static boolean isShared(String objectKey) {
        return objectKey.startsWith(POOL_PREFIX);
    }
}
