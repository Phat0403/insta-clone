package dev.instaclone.datagen.core;

import java.nio.charset.StandardCharsets;
import java.util.SplittableRandom;

/**
 * Independent random streams derived from one seed: each table or concern draws from its own
 * stream (seeded with {@code hash(seed, name)}), so changing how comments are generated does not
 * shift the follow edges. Nothing here reads the clock.
 */
public final class Streams {

    private final long seed;

    public Streams(long seed) {
        this.seed = seed;
    }

    public SplittableRandom stream(String name) {
        return new SplittableRandom(mix(seed ^ fnv1a64(name)));
    }

    /** SplitMix64 finalizer: spreads nearby inputs over the whole 64-bit range. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long fnv1a64(String text) {
        long hash = 0xCBF29CE484222325L;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xFF;
            hash *= 0x100000001B3L;
        }
        return hash;
    }
}
