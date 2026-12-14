package dev.instaclone.worker.media;

import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.common.storage.StorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/** Object storage as the media pipeline uses it: originals in, outputs out, deletes. */
@Component
public class MediaStorage {

    static final String WEBP = "image/webp";

    private final S3Client s3;
    private final StorageProperties storage;

    public MediaStorage(S3Client s3, StorageProperties storage) {
        this.s3 = s3;
        this.storage = storage;
    }

    /** Thrown when the original is gone (deleted with its post, or never uploaded). */
    public static final class OriginalMissing extends Exception {
        public OriginalMissing(String key) {
            super("No original at " + key);
        }
    }

    /**
     * Streams an original to {@code target} (never fully in memory) and returns the SHA-256 of its
     * bytes as hex.
     */
    public String download(String location, String key, Path target) throws IOException, OriginalMissing {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = new DigestInputStream(
                s3.getObject(request -> request.bucket(storage.bucketFor(location)).key(key)), sha);
                OutputStream out = Files.newOutputStream(target)) {
            in.transferTo(out);
        } catch (NoSuchKeyException e) {
            throw new OriginalMissing(key);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    /**
     * Writes an output unless it is already there (a retry, or another post with the same image):
     * keys are content- and settings-addressed, so an existing object has exactly these bytes.
     */
    public void putOutputIfAbsent(String key, byte[] webp) {
        if (exists(key)) {
            return;
        }
        s3.putObject(request -> request.bucket(storage.bucket()).key(key)
                        .contentType(WEBP)
                        .cacheControl(MediaKeys.CACHE_CONTROL),
                RequestBody.fromBytes(webp));
    }

    private boolean exists(String key) {
        try {
            s3.headObject(request -> request.bucket(storage.bucket()).key(key));
            return true;
        } catch (S3Exception e) {
            // HEAD has no body, so a missing object is just a 404 status.
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    /** Deletes every output of one original (all pipeline versions). */
    public void deleteOutputs(String sha256Hex) {
        List<ObjectIdentifier> keys = s3.listObjectsV2Paginator(request -> request.bucket(storage.bucket())
                        .prefix(MediaKeys.outputPrefix(sha256Hex)))
                .contents().stream()
                .map(S3Object::key)
                .map(key -> ObjectIdentifier.builder().key(key).build())
                .toList();
        deleteFromBucket(storage.bucket(), keys);
    }

    /** Deleting a missing object is not an error in S3, so repeating a delete is harmless. */
    public void delete(String location, List<String> keys) {
        deleteFromBucket(storage.bucketFor(location), keys.stream().map(key -> ObjectIdentifier.builder().key(key).build()).toList());
    }

    private void deleteFromBucket(String bucket, List<ObjectIdentifier> keys) {
        // DeleteObjects takes at most 1,000 keys.
        for (int from = 0; from < keys.size(); from += 1000) {
            List<ObjectIdentifier> chunk = keys.subList(from, Math.min(keys.size(), from + 1000));
            s3.deleteObjects(request -> request.bucket(bucket).delete(d -> d.objects(chunk).quiet(true)));
        }
    }
}
