package dev.instaclone.common.storage;

/**
 * Object keys. Media bytes never change once uploaded, so a key can be cached forever. In the
 * public bucket everything under {@code originals/} and {@code m/} is publicly readable (bucket
 * policy locally, CDN in the cloud); the uploads bucket has no public access at all.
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

    /**
     * A processed output, addressed by the original's content and the pipeline settings version:
     * {@code m/<sha256 hex>/v<version>/<name>.webp}. Reprocessing the same image writes the same
     * keys; media rows with identical originals share them.
     */
    public static String output(String sha256Hex, int version, String name) {
        return outputPrefix(sha256Hex) + "v" + version + "/" + name + ".webp";
    }

    /** Every output of one original, all versions. */
    public static String outputPrefix(String sha256Hex) {
        return "m/" + sha256Hex + "/";
    }
}
