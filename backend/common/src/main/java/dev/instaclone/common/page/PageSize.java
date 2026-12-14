package dev.instaclone.common.page;

/** Page size rules shared by every list endpoint: default 20, allowed 1 to 50. */
public final class PageSize {

    public static final int DEFAULT = 20;
    public static final int MAX = 50;

    private PageSize() {
    }

    public static int resolve(Integer requested) {
        if (requested == null) {
            return DEFAULT;
        }
        if (requested < 1 || requested > MAX) {
            throw new InvalidPageException(InvalidPageException.Kind.PAGE_SIZE,
                    "limit must be between 1 and %d".formatted(MAX));
        }
        return requested;
    }
}
