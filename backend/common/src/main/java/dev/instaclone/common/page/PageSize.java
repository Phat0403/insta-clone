package dev.instaclone.common.page;

/** Page size rules shared by list endpoints: default 20, allowed 1 to 50 unless a list sets its own. */
public final class PageSize {

    public static final int DEFAULT = 20;
    public static final int MAX = 50;

    private PageSize() {
    }

    public static int resolve(Integer requested) {
        return resolve(requested, DEFAULT, MAX);
    }

    /** For lists with their own bounds, e.g. a message thread's longer pages. */
    public static int resolve(Integer requested, int defaultSize, int max) {
        if (requested == null) {
            return defaultSize;
        }
        if (requested < 1 || requested > max) {
            throw new InvalidPageException(InvalidPageException.Kind.PAGE_SIZE,
                    "limit must be between 1 and %d".formatted(max));
        }
        return requested;
    }
}
