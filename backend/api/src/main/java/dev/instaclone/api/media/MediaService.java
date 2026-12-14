package dev.instaclone.api.media;

import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.api.ratelimit.RateLimiter;
import dev.instaclone.api.web.ApiProblem;
import dev.instaclone.common.account.FieldError;
import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.storage.StorageProperties;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

/**
 * Upload lifecycle: issue a presigned PUT ({@code PENDING}), confirm against storage
 * ({@code UPLOADED}), and attach/detach for the posts and avatars that use media. Image bytes
 * never pass through the API.
 */
@Service
public class MediaService {

    static final String UPLOAD_RULE = "upload-user";

    private final JdbcClient jdbc;
    private final S3Client s3;
    private final S3Presigner presigner;
    private final StorageProperties storage;
    private final MediaProperties media;
    private final RateLimiter rateLimiter;
    private final IdGenerator ids;
    private final Clock clock;

    public MediaService(JdbcClient jdbc, S3Client s3, S3Presigner presigner, StorageProperties storage,
            MediaProperties media, RateLimiter rateLimiter, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.s3 = s3;
        this.presigner = presigner;
        this.storage = storage;
        this.media = media;
        this.rateLimiter = rateLimiter;
        this.ids = ids;
        this.clock = clock;
    }

    public UploadTicket issueUpload(long ownerId, String contentType, Long sizeBytes) {
        List<FieldError> errors = new ArrayList<>(2);
        if (contentType == null || !media.allowedTypes().contains(contentType)) {
            errors.add(new FieldError("contentType", "Use one of: " + String.join(", ", media.allowedTypes())));
        }
        if (sizeBytes == null || sizeBytes < 1 || sizeBytes > media.maxSizeBytes()) {
            errors.add(new FieldError("sizeBytes", "Size must be between 1 and %d bytes".formatted(media.maxSizeBytes())));
        }
        if (!errors.isEmpty()) {
            throw ApiProblem.validation(errors);
        }
        RateLimiter.Decision decision = rateLimiter.consume(UPLOAD_RULE, Long.toString(ownerId));
        if (!decision.allowed()) {
            throw ApiProblem.rateLimited(decision.retryAfter());
        }

        long mediaId = ids.next();
        String key = MediaKeys.original(mediaId);
        jdbc.sql("""
                INSERT INTO media (id, owner_id, status, content_type, declared_size, object_key, created_at)
                VALUES (:id, :owner, 'PENDING', :type, :size, :key, :now)""")
                .param("id", mediaId)
                .param("owner", ownerId)
                .param("type", contentType)
                .param("size", sizeBytes)
                .param("key", key)
                .param("now", Timestamp.from(clock.instant()))
                .update();

        // Content type, length and cache header are signed: storage refuses a PUT that differs.
        PresignedPutObjectRequest presigned = presigner.presignPutObject(presign -> presign
                .signatureDuration(media.uploadUrlTtl())
                .putObjectRequest(PutObjectRequest.builder()
                        .bucket(storage.bucket())
                        .key(key)
                        .contentType(contentType)
                        .contentLength(sizeBytes)
                        .cacheControl(MediaKeys.CACHE_CONTROL)
                        .build()));
        Map<String, String> headers = new LinkedHashMap<>();
        presigned.signedHeaders().forEach((name, values) -> {
            if (!name.equalsIgnoreCase("host")) {
                headers.put(canonicalHeaderName(name), String.join(",", values));
            }
        });
        return new UploadTicket(mediaId, presigned.url().toString(), headers, presigned.expiration());
    }

    /** Checks the uploaded object against the declaration; repeating it on an uploaded item changes nothing. */
    @Transactional
    public MediaItem confirm(long ownerId, long mediaId) {
        Row row = find(ownerId, mediaId).orElseThrow(ApiProblem::mediaNotFound);
        if (row.uploaded()) {
            return item(row);
        }
        HeadObjectResponse head;
        try {
            head = s3.headObject(request -> request.bucket(storage.bucket()).key(row.objectKey()));
        } catch (S3Exception e) {
            // HEAD has no body, so a missing object is just a 404 status.
            if (e.statusCode() == 404) {
                throw ApiProblem.uploadMissing();
            }
            throw e;
        }
        if (!row.contentType().equals(head.contentType()) || head.contentLength() > media.maxSizeBytes()) {
            s3.deleteObject(request -> request.bucket(storage.bucket()).key(row.objectKey()));
            throw ApiProblem.uploadMismatch();
        }
        jdbc.sql("UPDATE media SET status = 'UPLOADED', size_bytes = :size, uploaded_at = :now WHERE id = :id")
                .param("size", head.contentLength())
                .param("now", Timestamp.from(clock.instant()))
                .param("id", mediaId)
                .update();
        return item(new Row(row.id(), "UPLOADED", row.contentType(), head.contentLength(), row.objectKey()));
    }

    /**
     * Marks the owner's uploaded, unattached media as in use (by an avatar or a post), inside the
     * caller's transaction. Fails with 404 when missing or not owned (no probing other users' ids),
     * 409 when still pending or already in use.
     */
    public void attach(long ownerId, long mediaId) {
        int updated = jdbc.sql("""
                UPDATE media SET attached_at = :now, detached_at = NULL
                WHERE id = :id AND owner_id = :owner AND status = 'UPLOADED' AND attached_at IS NULL""")
                .param("now", Timestamp.from(clock.instant()))
                .param("id", mediaId)
                .param("owner", ownerId)
                .update();
        if (updated == 1) {
            return;
        }
        Row row = find(ownerId, mediaId).orElseThrow(ApiProblem::mediaNotFound);
        throw row.uploaded() ? ApiProblem.mediaInUse() : ApiProblem.mediaNotUploaded();
    }

    /**
     * Attaches all of {@code mediaIds} or none (the caller's transaction rolls back on the thrown
     * problem). Missing or not owned wins over pending or in use, so other users' ids cannot be probed.
     */
    public void attachAll(long ownerId, List<Long> mediaIds) {
        int updated = jdbc.sql("""
                UPDATE media SET attached_at = :now, detached_at = NULL
                WHERE id IN (:ids) AND owner_id = :owner AND status = 'UPLOADED' AND attached_at IS NULL""")
                .param("now", Timestamp.from(clock.instant()))
                .param("ids", mediaIds)
                .param("owner", ownerId)
                .update();
        if (updated == mediaIds.size()) {
            return;
        }
        int owned = jdbc.sql("SELECT count(*) FROM media WHERE id IN (:ids) AND owner_id = :owner")
                .param("ids", mediaIds)
                .param("owner", ownerId)
                .query(Integer.class)
                .single();
        if (owned < mediaIds.size()) {
            throw ApiProblem.mediaNotFound();
        }
        int pending = jdbc.sql("SELECT count(*) FROM media WHERE id IN (:ids) AND status = 'PENDING'")
                .param("ids", mediaIds)
                .query(Integer.class)
                .single();
        throw pending > 0 ? ApiProblem.mediaNotUploaded() : ApiProblem.mediaInUse();
    }

    /** Releases every media item of a post (it is being deleted). */
    public void detachPost(long postId) {
        jdbc.sql("""
                UPDATE media SET attached_at = NULL, detached_at = :now
                WHERE id IN (SELECT media_id FROM post_media WHERE post_id = :post)""")
                .param("now", Timestamp.from(clock.instant()))
                .param("post", postId)
                .update();
    }

    /** Releases media so the cleanup job deletes it after the grace period. */
    public void detach(long mediaId) {
        jdbc.sql("UPDATE media SET attached_at = NULL, detached_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant()))
                .param("id", mediaId)
                .update();
    }

    private Optional<Row> find(long ownerId, long mediaId) {
        return jdbc.sql("SELECT id, status, content_type, size_bytes, object_key FROM media WHERE id = :id AND owner_id = :owner")
                .param("id", mediaId)
                .param("owner", ownerId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("status"), rs.getString("content_type"),
                        (Long) rs.getObject("size_bytes"), rs.getString("object_key")))
                .optional();
    }

    private MediaItem item(Row row) {
        return new MediaItem(row.id(), row.status(), row.contentType(), row.sizeBytes(), media.publicUrl(row.objectKey()));
    }

    /** {@code content-type} -> {@code Content-Type}, the spelling clients copy into their request. */
    private static String canonicalHeaderName(String name) {
        StringBuilder result = new StringBuilder(name.length());
        boolean upper = true;
        for (char c : name.toCharArray()) {
            result.append(upper ? Character.toUpperCase(c) : Character.toLowerCase(c));
            upper = c == '-';
        }
        return result.toString();
    }

    private record Row(long id, String status, String contentType, Long sizeBytes, String objectKey) {

        boolean uploaded() {
            return "UPLOADED".equals(status);
        }
    }

    public record UploadTicket(long mediaId, String uploadUrl, Map<String, String> headers, Instant expiresAt) {
    }

    /** Only ever built for UPLOADED media, so it always has a public URL. */
    public record MediaItem(long id, String status, String contentType, Long sizeBytes, String url) {
    }
}
