package dev.instaclone.datagen.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.f4b6a3.tsid.Tsid;
import java.util.SplittableRandom;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class DeterministicCoreTest {

    @Test
    void sameSeedAndNameGiveTheSameSequence() {
        assertThat(draws(new Streams(42).stream("follows"))).isEqualTo(draws(new Streams(42).stream("follows")));
    }

    @Test
    void otherSeedsAndOtherNamesGiveOtherSequences() {
        long[] base = draws(new Streams(42).stream("follows"));

        assertThat(draws(new Streams(43).stream("follows"))).isNotEqualTo(base);
        assertThat(draws(new Streams(42).stream("comments"))).isNotEqualTo(base);
    }

    @Test
    void synthesizedTsidsDecodeToTheirTimestampAndSortLikeIt() {
        long[] times = {1_764_547_200_000L, 1_764_547_200_000L, 1_764_547_200_001L, 1_770_000_000_000L};
        long[] ids = new long[times.length];
        for (int i = 0; i < times.length; i++) {
            ids[i] = SyntheticIds.tsid(times[i], i);
            assertThat(Tsid.from(ids[i]).getUnixMilliseconds()).isEqualTo(times[i]);
        }

        assertThat(ids).isSorted().doesNotHaveDuplicates();
    }

    private static long[] draws(SplittableRandom random) {
        return LongStream.range(0, 16).map(i -> random.nextLong()).toArray();
    }
}
