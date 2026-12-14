package dev.instaclone.datagen.core;

/**
 * TSIDs built from a synthetic timestamp instead of the clock: the high 42 bits are the
 * milliseconds since the TSID epoch (2020-01-01, as tsid-creator uses), the low 22 bits a
 * sequence. Ids therefore sort like their {@code created_at}, which the feed cursor relies on.
 * Within one table the sequence is the row's position in time order, so two rows can only share
 * an id if more than 4,194,304 of them fall in the same millisecond.
 */
public final class SyntheticIds {

    public static final long TSID_EPOCH_MS = 1_577_836_800_000L;
    private static final long SEQUENCE_MASK = (1L << 22) - 1;

    private SyntheticIds() {
    }

    public static long tsid(long epochMs, long sequence) {
        if (epochMs < TSID_EPOCH_MS) {
            throw new IllegalArgumentException("Timestamps before 2020 cannot be TSIDs: " + epochMs);
        }
        return ((epochMs - TSID_EPOCH_MS) << 22) | (sequence & SEQUENCE_MASK);
    }
}
