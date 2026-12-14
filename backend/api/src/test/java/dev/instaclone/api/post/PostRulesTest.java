package dev.instaclone.api.post;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.account.FieldError;
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class PostRulesTest {

    private static final String EMOJI = "\uD83C\uDF05"; // one code point, two UTF-16 units

    @Test
    void acceptsOneToTenDistinctMedia() {
        assertThat(PostRules.check(List.of(1L), null)).isEmpty();
        assertThat(PostRules.check(LongStream.rangeClosed(1, 10).boxed().toList(), "")).isEmpty();
    }

    @Test
    void rejectsNoMediaElevenMediaAndRepeats() {
        assertThat(fields(PostRules.check(List.of(), null))).containsExactly("mediaIds");
        assertThat(fields(PostRules.check(LongStream.rangeClosed(1, 11).boxed().toList(), null))).containsExactly("mediaIds");
        assertThat(PostRules.check(List.of(1L, 2L, 1L), null)).singleElement()
                .satisfies(error -> assertThat(error.message()).contains("only once"));
        assertThat(fields(PostRules.check(Arrays.asList(1L, null), null))).containsExactly("mediaIds");
    }

    @Test
    void captionLimitIsCountedInCodePoints() {
        String atLimit = "a".repeat(2_199) + EMOJI;
        String overLimit = EMOJI.repeat(2_201);

        assertThat(atLimit.length()).isEqualTo(2_201);
        assertThat(PostRules.check(List.of(1L), atLimit)).isEmpty();
        assertThat(fields(PostRules.check(List.of(1L), overLimit))).containsExactly("caption");
    }

    private static List<String> fields(List<FieldError> errors) {
        return errors.stream().map(FieldError::field).toList();
    }
}
