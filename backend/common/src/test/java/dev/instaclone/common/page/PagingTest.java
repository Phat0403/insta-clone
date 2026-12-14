package dev.instaclone.common.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PagingTest {

    @Test
    void tsidCursorsCarryTheIdsTimestampAndRejectAMismatch() {
        long id = com.github.f4b6a3.tsid.TsidCreator.getTsid().toLong();
        KeysetCursor cursor = KeysetCursor.ofTsid(id);

        assertThat(KeysetCursor.decodeTsidOrNull(cursor.encode())).isEqualTo(cursor);
        assertThat(KeysetCursor.decodeTsidOrNull(null)).isNull();
        assertThatThrownBy(() -> KeysetCursor.decodeTsidOrNull(new KeysetCursor(cursor.sortKey() - 1, id).encode()))
                .isInstanceOf(InvalidPageException.class);
        assertThatThrownBy(() -> KeysetCursor.decodeTsidOrNull("not-a-cursor"))
                .isInstanceOf(InvalidPageException.class);
    }

    @Test
    void cursorRoundTrips() {
        KeysetCursor cursor = new KeysetCursor(1_765_700_000_123_456L, 7_312_456_789_012_345_678L);

        assertThat(KeysetCursor.decodeOrNull(cursor.encode())).isEqualTo(cursor);
        assertThat(cursor.encode()).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void missingCursorMeansFirstPage() {
        assertThat(KeysetCursor.decodeOrNull(null)).isNull();
        assertThat(KeysetCursor.decodeOrNull("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-cursor", "!!!", "djE6YWJjOjE", "djI6MTox", "djE6MTo5OTk5OTk5OTk5OTk5OTk5OTk5OTk"})
    void rejectsGarbageTamperedAndOutOfRangeCursors(String cursor) {
        // djE6YWJjOjE = "v1:abc:1", djI6MTox = "v2:1:1", last = id with too many digits
        assertThatThrownBy(() -> KeysetCursor.decodeOrNull(cursor))
                .isInstanceOfSatisfying(InvalidPageException.class,
                        e -> assertThat(e.kind()).isEqualTo(InvalidPageException.Kind.CURSOR));
    }

    @Test
    void rejectsACursorWithAlteredBytes() {
        byte[] bytes = Base64.getUrlDecoder().decode(new KeysetCursor(10, 20).encode());
        bytes[0] = 'x';
        String tampered = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        assertThat(new String(bytes, StandardCharsets.US_ASCII)).startsWith("x1:");
        assertThatThrownBy(() -> KeysetCursor.decodeOrNull(tampered)).isInstanceOf(InvalidPageException.class);
    }

    @Test
    void pageSizeDefaultsAndBounds() {
        assertThat(PageSize.resolve(null)).isEqualTo(20);
        assertThat(PageSize.resolve(1)).isEqualTo(1);
        assertThat(PageSize.resolve(50)).isEqualTo(50);
        for (int invalid : new int[] {0, -1, 51}) {
            assertThatThrownBy(() -> PageSize.resolve(invalid))
                    .isInstanceOfSatisfying(InvalidPageException.class,
                            e -> assertThat(e.kind()).isEqualTo(InvalidPageException.Kind.PAGE_SIZE));
        }
    }
}
