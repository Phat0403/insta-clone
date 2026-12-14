package dev.instaclone.datagen;

import dev.instaclone.common.storage.MediaKeys;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * The real photos synthetic posts reuse (backend/datagen/image-pool, CC0, see LICENSES.md),
 * uploaded once under {@code originals/pool/<hash>.jpg}, where the hash is the first 128 bits of
 * the content's SHA-256 (keys must fit {@code media.object_key varchar(64)}): an existing key is
 * skipped, so running twice never adds objects.
 */
public final class ImagePool {

    public record PoolImage(String file, String key, long sizeBytes) {
    }

    private final S3Client s3;
    private final String bucket;

    public ImagePool(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    /** The pool images in file-name order (stable across runs), without uploading. */
    public static List<PoolImage> describe() throws IOException {
        List<PoolImage> images = new ArrayList<>();
        for (Resource resource : resources()) {
            byte[] bytes = read(resource);
            images.add(new PoolImage(resource.getFilename(), key(bytes), bytes.length));
        }
        return images;
    }

    /** Uploads missing pool images; returns them all. */
    public List<PoolImage> upload() throws IOException {
        List<PoolImage> images = new ArrayList<>();
        int uploaded = 0;
        for (Resource resource : resources()) {
            byte[] bytes = read(resource);
            String key = key(bytes);
            if (!exists(key)) {
                s3.putObject(request -> request.bucket(bucket).key(key).contentType("image/jpeg")
                        .cacheControl(MediaKeys.CACHE_CONTROL), RequestBody.fromBytes(bytes));
                uploaded++;
            }
            images.add(new PoolImage(resource.getFilename(), key, bytes.length));
        }
        System.out.printf("image pool  %,13d images, %d uploaded, %d already there%n", images.size(), uploaded,
                images.size() - uploaded);
        return images;
    }

    private boolean exists(String key) {
        try {
            s3.headObject(request -> request.bucket(bucket).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    private static List<Resource> resources() throws IOException {
        Resource[] found = new PathMatchingResourcePatternResolver().getResources("classpath*:image-pool/*.jpg");
        if (found.length == 0) {
            throw new IllegalStateException("No pool images on the classpath (image-pool/*.jpg)");
        }
        return Arrays.stream(found).sorted(Comparator.comparing(Resource::getFilename)).toList();
    }

    private static byte[] read(Resource resource) throws IOException {
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        }
    }

    static String key(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return MediaKeys.POOL_PREFIX + HexFormat.of().formatHex(digest, 0, 16) + ".jpg";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
