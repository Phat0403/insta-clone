package dev.instaclone.common.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ProfileTextTest {

    private static final String EMOJI = "\uD83D\uDE00"; // one code point, two UTF-16 units

    @ParameterizedTest
    @CsvSource({"a, 50, true", "a, 51, false", EMOJI + ", 50, true", EMOJI + ", 51, false"})
    void displayNameLimitIsFiftyCodePoints(String unit, int count, boolean valid) {
        assertThat(ProfileText.displayName(unit.repeat(count)).isValid()).isEqualTo(valid);
    }

    @ParameterizedTest
    @CsvSource({"a, 150, true", "a, 151, false", EMOJI + ", 150, true", EMOJI + ", 151, false"})
    void bioLimitIsOneHundredFiftyCodePoints(String unit, int count, boolean valid) {
        assertThat(ProfileText.bio(unit.repeat(count)).isValid()).isEqualTo(valid);
    }

    @Test
    void trimsWhitespace() {
        assertThat(ProfileText.displayName("  Ana  ").value()).isEqualTo("Ana");
        assertThat(ProfileText.bio("\n  Hi there \n").value()).isEqualTo("Hi there");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t "})
    void emptyAfterTrimmingBecomesNull(String raw) {
        assertThat(ProfileText.displayName(raw)).isEqualTo(new ProfileText.Result(null, null));
        assertThat(ProfileText.bio(raw)).isEqualTo(new ProfileText.Result(null, null));
    }

    @Test
    void nullStaysNull() {
        assertThat(ProfileText.displayName(null).value()).isNull();
        assertThat(ProfileText.bio(null).isValid()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ana\nNguyen", "Ana\r\nNguyen", "Ana\tNguyen", "Ana\u0000"})
    void rejectsLineBreaksAndControlCharactersInDisplayName(String raw) {
        assertThat(ProfileText.displayName(raw).errorIfAny())
                .hasValueSatisfying(error -> assertThat(error.field()).isEqualTo("displayName"));
    }

    @Test
    void keepsLineBreaksInBioAsNewlines() {
        assertThat(ProfileText.bio("line one\r\nline two\rthree").value()).isEqualTo("line one\nline two\nthree");
    }

    @Test
    void rejectsOtherControlCharactersInBio() {
        assertThat(ProfileText.bio("tab\there").errorIfAny())
                .hasValueSatisfying(error -> assertThat(error.field()).isEqualTo("bio"));
    }

    @Test
    void normalizesToNfcBeforeCounting() {
        String decomposed = "e\u0301".repeat(50); // 100 code points, 50 after NFC

        ProfileText.Result result = ProfileText.displayName(decomposed);

        assertThat(result.isValid()).isTrue();
        assertThat(result.value()).isEqualTo("\u00e9".repeat(50));
    }

    @Test
    void fittedDisplayNameCutsToFiftyCodePointsAndDropsControlCharacters() {
        assertThat(ProfileText.fittedDisplayName("  Ana\tDev\u0007 ")).isEqualTo("AnaDev");
        assertThat(ProfileText.fittedDisplayName(EMOJI.repeat(60))).isEqualTo(EMOJI.repeat(50));
        assertThat(ProfileText.fittedDisplayName("a".repeat(49) + " b")).isEqualTo("a".repeat(49));
        assertThat(ProfileText.displayName(ProfileText.fittedDisplayName("x".repeat(80))).isValid()).isTrue();
    }

    @Test
    void fittedDisplayNameOfNothingIsNull() {
        assertThat(ProfileText.fittedDisplayName(null)).isNull();
        assertThat(ProfileText.fittedDisplayName(" \u0000 ")).isNull();
    }
}
