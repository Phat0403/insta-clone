package dev.instaclone.common.page;

/** A list request with a cursor or page size the API cannot accept; reported as 400. */
public class InvalidPageException extends RuntimeException {

    public enum Kind {
        CURSOR,
        PAGE_SIZE
    }

    private final Kind kind;

    public InvalidPageException(Kind kind, String message) {
        super(message, null, false, false);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
