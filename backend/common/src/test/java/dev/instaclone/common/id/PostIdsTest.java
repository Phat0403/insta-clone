package dev.instaclone.common.id;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.f4b6a3.tsid.TsidFactory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

class PostIdsTest {

    @Test
    void scoreThenIdMatchesIdOrderInsideOneMillisecond() {
        Instant sameMillisecond = Instant.parse("2026-06-01T00:00:00Z");
        TsidFactory same = TsidFactory.builder()
                .withClock(Clock.fixed(sameMillisecond, ZoneOffset.UTC))
                .build();
        TsidFactory later = TsidFactory.builder()
                .withClock(Clock.fixed(sameMillisecond.plusMillis(5), ZoneOffset.UTC))
                .build();

        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ids.add(same.create().toLong());
        }
        ids.add(later.create().toLong());

        assertThat(ids.stream().map(PostIds::epochMillis).distinct().count())
                .as("at least two ids share a millisecond, so the tie-break is actually tested")
                .isLessThan(ids.size());

        List<Long> byId = ids.stream().sorted(Comparator.reverseOrder()).toList();
        List<Long> byScoreThenId = ids.stream()
                .sorted(Comparator.comparingLong(PostIds::epochMillis).reversed()
                        .thenComparing(Comparator.reverseOrder()))
                .toList();

        assertThat(byScoreThenId).isEqualTo(byId);
    }
}
