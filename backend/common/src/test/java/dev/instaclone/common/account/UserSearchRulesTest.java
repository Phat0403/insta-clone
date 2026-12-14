package dev.instaclone.common.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UserSearchRulesTest {

    @ParameterizedTest(name = "[{0}] -> [{1}], searchable={2}, matchable={3}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "\" @ANA \" | ana | true  | true",
        "a          | a   | false | true",
        "an         | an  | true  | true",
        "an%        | an% | true  | false",
        "@@an       | @an | true  | false",
        "Ana.Dev_1  | ana.dev_1 | true | true",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa | aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa | true | false",
    })
    void normalizesAndClassifies(String raw, String normalized, boolean longEnough, boolean canMatch) {
        String query = UserSearchRules.normalize(raw);

        assertThat(query).isEqualTo(normalized);
        assertThat(UserSearchRules.checkLength(query).isEmpty()).isEqualTo(longEnough);
        assertThat(UserSearchRules.canMatch(query)).isEqualTo(canMatch);
    }

    @ParameterizedTest(name = "limit {0} valid={1}")
    @CsvSource({"0, false", "1, true", "10, true", "20, true", "21, false"})
    void limitMustBeOneToTwenty(int limit, boolean valid) {
        assertThat(UserSearchRules.checkLimit(limit).isEmpty()).isEqualTo(valid);
    }

    @org.junit.jupiter.api.Test
    void defaultLimitIsTen() {
        assertThat(UserSearchRules.checkLimit(null)).isEmpty();
        assertThat(UserSearchRules.limitOrDefault(null)).isEqualTo(10);
    }
}
