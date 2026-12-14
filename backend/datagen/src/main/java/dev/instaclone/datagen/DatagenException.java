package dev.instaclone.datagen;

/** A refusal or failure the CLI reports as a message and a non-zero exit status. */
public class DatagenException extends RuntimeException {

    public DatagenException(String message) {
        super(message);
    }
}
