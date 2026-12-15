package dev.instaclone.common.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DerivedUsernamesTest {

    @ParameterizedTest
    @CsvSource({
            "ana.dev@gmail.com, ana.dev",
            "Ana.Dev+pics@gmail.com, ana.dev",
            "ANA_DEV@example.com, ana_dev",
            "ana-maria.l\u00f3pez@example.com, anamaria.lopez",
            "..ana...dev..@example.com, ana.dev",
            "ab@example.com, user_ab",
            "a.@example.com, user_a",
            "+tag@example.com, user",
            "\u540d\u524d@example.jp, user",
            "abcdefghijklmnopqrstuvwxyz0123456789@example.com, abcdefghijklmnopqrstuvwxyz0123",
            "abcdefghijklmnopqrstuvwxyz012.4@example.com, abcdefghijklmnopqrstuvwxyz012"})
    void baseFollowsTheUsernameRules(String email, String expected) {
        String base = DerivedUsernames.base(email);

        assertThat(base).isEqualTo(expected);
        assertThat(CredentialRules.isWellFormedUsername(base)).isTrue();
        assertThat(base).doesNotStartWith(".").doesNotEndWith(".").doesNotContain("..");
    }

    @Test
    void candidatesStartWithTheBaseThenCountUp() {
        List<String> candidates = DerivedUsernames.candidates("ana.dev@gmail.com");

        assertThat(candidates).hasSize(DerivedUsernames.NUMBERED_CANDIDATES + 1);
        assertThat(candidates.subList(0, 3)).containsExactly("ana.dev", "ana.dev1", "ana.dev2");
        assertThat(candidates.getLast()).isEqualTo("ana.dev99");
        assertThat(candidates).doesNotHaveDuplicates()
                .allSatisfy(candidate -> assertThat(CredentialRules.checkUsername(candidate)).isEmpty());
    }

    @Test
    void reservedBaseIsSkipped() {
        assertThat(DerivedUsernames.candidates("Admin@example.com")).first().isEqualTo("admin1");
    }

    @Test
    void numberedCandidatesOfAMaximumLengthBaseStayWithinTheLimit() {
        String base = DerivedUsernames.base("abcdefghijklmnopqrstuvwxyz0123@example.com");

        assertThat(DerivedUsernames.numbered(base, 7)).isEqualTo("abcdefghijklmnopqrstuvwxyz0127");
        assertThat(DerivedUsernames.numbered(base, 42)).isEqualTo("abcdefghijklmnopqrstuvwxyz0142");
        assertThat(DerivedUsernames.candidates("abcdefghijklmnopqrstuvwxyz0123@example.com"))
                .allSatisfy(candidate -> assertThat(candidate).hasSizeLessThanOrEqualTo(CredentialRules.USERNAME_MAX));
    }

    @Test
    void stemCutAtAPeriodStaysValidBecauseTheDigitsFollowIt() {
        String base = "abcdefghijklmnopqrstuvwxyz0.xy";

        String numbered = DerivedUsernames.numbered(base, 10);

        assertThat(numbered).isEqualTo("abcdefghijklmnopqrstuvwxyz0.10");
        assertThat(CredentialRules.checkUsername(numbered)).isEmpty();
    }
}
