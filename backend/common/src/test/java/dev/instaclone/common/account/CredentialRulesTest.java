package dev.instaclone.common.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CredentialRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {"ana_dev", "ana.dev", "a.b_c", "abc", "x2y", "abcdefghijklmnopqrstuvwxyz0123"})
    void acceptsValidUsernames(String username) {
        assertThat(CredentialRules.checkUsername(username)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "ana-dev", ".ana", "ana.", "an..a", "ana dev", "anä", "abcdefghijklmnopqrstuvwxyz01234"})
    void rejectsInvalidUsernames(String username) {
        assertThat(CredentialRules.checkUsername(username))
                .hasValueSatisfying(error -> assertThat(error.field()).isEqualTo("username"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"settings", "admin", "api", "accounts", "login", "logout", "signup", "search",
            "explore", "support", "help", "instagram"})
    void rejectsReservedUsernames(String username) {
        assertThat(CredentialRules.checkUsername(username))
                .hasValueSatisfying(error -> assertThat(error.message()).contains("not available"));
    }

    /** Reserved but already below the minimum length, so the length rule rejects them first. */
    @ParameterizedTest
    @ValueSource(strings = {"me", "p"})
    void rejectsShortReservedUsernames(String username) {
        assertThat(CredentialRules.checkUsername(username)).isPresent();
    }

    @Test
    void normalizesUppercaseUsernames() {
        String normalized = CredentialRules.normalizeUsername("  Ana_Dev ");

        assertThat(normalized).isEqualTo("ana_dev");
        assertThat(CredentialRules.checkUsername(normalized)).isEmpty();
    }

    @Test
    void normalizesEmailsToLowercase() {
        assertThat(CredentialRules.normalizeEmail("Ana@Example.com")).isEqualTo("ana@example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana@example.com", "a.b+c@mail.example.org"})
    void acceptsValidEmails(String email) {
        assertThat(CredentialRules.checkEmail(email)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana.example.com", "@example.com", "ana@example", "ana@@example.com", "a@b@c.com",
            "ana @example.com", "ana@example."})
    void rejectsMalformedEmails(String email) {
        assertThat(CredentialRules.checkEmail(email))
                .hasValueSatisfying(error -> assertThat(error.field()).isEqualTo("email"));
    }

    @Test
    void rejectsEmailsLongerThan254Characters() {
        String email = "a".repeat(250) + "@x.io";

        assertThat(CredentialRules.checkEmail(email)).isPresent();
    }

    @Test
    void rejectsShortPasswordWithMinimumLengthMessage() {
        assertThat(CredentialRules.checkPassword("abc1234", "ana_dev", "ana@example.com"))
                .hasValueSatisfying(error -> assertThat(error.message()).contains("at least 8"));
    }

    @Test
    void countsCodePointsNotUtf16Units() {
        String fourEmoji = "\uD83D\uDE00".repeat(4);

        assertThat(CredentialRules.checkPassword(fourEmoji, "ana_dev", "ana@example.com"))
                .hasValueSatisfying(error -> assertThat(error.message()).contains("at least 8"));
    }

    @Test
    void rejectsCommonPasswordCaseInsensitively() {
        assertThat(CredentialRules.checkPassword("password123", "ana_dev", "ana@example.com"))
                .hasValueSatisfying(error -> assertThat(error.message()).contains("too common"));
        assertThat(CredentialRules.checkPassword("PassWord123", "ana_dev", "ana@example.com")).isPresent();
    }

    @Test
    void rejectsPasswordEqualToUsernameOrEmail() {
        assertThat(CredentialRules.checkPassword("Ana_Dev_2026", "ana_dev_2026", "x@example.com")).isPresent();
        assertThat(CredentialRules.checkPassword("Ana@Example.com", "ana_dev", "ana@example.com")).isPresent();
    }

    @Test
    void acceptsLongPassphraseWithoutSymbols() {
        assertThat(CredentialRules.checkPassword("correct horse battery", "ana_dev", "ana@example.com")).isEmpty();
    }

    @Test
    void reportsEveryInvalidFieldAtOnce() {
        assertThat(CredentialRules.checkSignup("ab", "ana@example.com", "short"))
                .extracting(FieldError::field)
                .containsExactly("username", "password");
    }
}
