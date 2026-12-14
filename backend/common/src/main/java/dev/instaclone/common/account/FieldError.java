package dev.instaclone.common.account;

/** One invalid input field and a message a user can act on. */
public record FieldError(String field, String message) {
}
