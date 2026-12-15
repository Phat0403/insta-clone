package dev.instaclone.worker.media;

import static org.assertj.core.api.Assertions.assertThat;

import dev.instaclone.common.id.IdGenerator;
import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.common.media.PostPublisher;
import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.common.storage.StorageProperties;
import dev.instaclone.common.test.Http;
import dev.instaclone.common.test.SharedMinio;
import dev.instaclone.worker.jobs.IdempotentHandlerContract;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobsIntegrationTest;
import dev.instaclone.worker.media.processing.ImagePipeline;
import dev.instaclone.worker.media.processing.TestImages;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

/** The pipeline end to end: Postgres, MinIO and libvips, with the job runner. */
class MediaPipelineIT extends JobsIntegrationTest {

    static final Duration WAIT = Duration.ofSeconds(30);
    static final S3Client S3 = SharedMinio.client();

    @Autowired
    IdGenerator ids;

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    ProcessPostMediaHandler processHandler;

    @Autowired
    PostPublishedHandler publishedHandler;

    @Autowired
    MediaCleanupHandler cleanupHandler;

    @Autowired
    ImagePipeline pipeline;

    @Autowired
    MediaStorage storage;

    @Autowired
    StorageProperties storageProperties;

    @Autowired
    PostPublisher publisher;

    @Autowired
    ObservationRegistry observations;

    @Autowired
    MediaProcessingProperties processingProperties;

    @Autowired
    MediaBackfillEndpoint backfill;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @BeforeEach
    void emptyOutputs() {
        List<String> outputs = keys(SharedMinio.BUCKET, "m/");
        if (!outputs.isEmpty()) {
            storage.delete(StorageProperties.PUBLIC, outputs);
        }
    }

    @Test
    void aProcessingPostIsProcessedPublishedAndItsOriginalDeleted() {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(4000, 3000));
        long post = insertPost(author, "PROCESSING", media);
        long timedBefore = meters.get("posts.upload_to_visible").timer().count();
        startRunner("pipeline", processHandler, publishedHandler, cleanupHandler);

        long job = enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post), MediaJobs.PROCESS_OPTIONS);
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(postStatus(post)).isEqualTo("PUBLISHED");
        Map<String, Object> row = jdbc.queryForMap("""
                select processing_state, width, height, blurhash, encode(content_sha256, 'hex') as sha,
                       jsonb_array_length(variants) as variants from media where id = ?""", media);
        assertThat(row).containsEntry("processing_state", "PROCESSED").containsEntry("width", 4000)
                .containsEntry("height", 3000).containsEntry("variants", 4);
        assertThat((String) row.get("blurhash")).hasSize(28);
        String sha = (String) row.get("sha");
        assertThat(keys(SharedMinio.BUCKET, MediaKeys.outputPrefix(sha))).containsExactlyInAnyOrder(
                MediaKeys.output(sha, ImagePipeline.VERSION, "master"), MediaKeys.output(sha, ImagePipeline.VERSION, "w1080"),
                MediaKeys.output(sha, ImagePipeline.VERSION, "w640"), MediaKeys.output(sha, ImagePipeline.VERSION, "w320"));
        // Served publicly with an immutable, year-long cache policy.
        HttpResponse<String> served = Http.get(SharedMinio.MINIO.getS3URL() + "/" + SharedMinio.BUCKET + "/"
                + MediaKeys.output(sha, ImagePipeline.VERSION, "w320"));
        assertThat(served.statusCode()).isEqualTo(200);
        assertThat(served.headers().firstValue("Content-Type")).hasValue("image/webp");
        assertThat(served.headers().firstValue("Cache-Control")).hasValue("public, max-age=31536000, immutable");
        // Downstream work once, the timer once, the original gone, the post counted.
        await(WAIT, () -> jobCount(MediaJobs.POST_PUBLISHED, "SUCCEEDED") == 1 && jobCount(MediaJobs.CLEANUP, "SUCCEEDED") == 1);
        assertThat(meters.get("posts.upload_to_visible").timer().count() - timedBefore).isEqualTo(1);
        assertThat(keys(SharedMinio.UPLOADS_BUCKET, MediaKeys.original(media))).isEmpty();
        assertThat(jdbc.queryForObject("select post_count from users where id = ?", Integer.class, author)).isEqualTo(1);
    }

    @Test
    void oneRejectedImageFailsThePostWithAReasonAndNothingIsPublished() {
        long author = insertUser();
        long good = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long pdf = insertMedia(author, StorageProperties.UPLOADS,
                "%PDF-1.4\n1 0 obj << >> endobj\n".getBytes(StandardCharsets.US_ASCII));
        long alsoGood = insertMedia(author, StorageProperties.UPLOADS, TestImages.png(700, 500));
        long post = insertPost(author, "PROCESSING", good, pdf, alsoGood);
        startRunner("pipeline", processHandler, publishedHandler, cleanupHandler);

        long job = enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post), MediaJobs.PROCESS_OPTIONS);
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(jdbc.queryForMap("select status, failure_reason from posts where id = ?", post))
                .containsEntry("status", "FAILED")
                .containsEntry("failure_reason", ImagePipeline.Reason.UNSUPPORTED_TYPE.message);
        assertThat(jdbc.queryForObject("select processing_state from media where id = ?", String.class, pdf))
                .isEqualTo("REJECTED");
        assertThat(jobCount(MediaJobs.POST_PUBLISHED, null)).isZero();
        assertThat(jdbc.queryForObject("select post_count from users where id = ?", Integer.class, author)).isZero();
    }

    @Test
    void aStorageOutageIsRetriedAndThePostStillPublishes() {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PROCESSING", media);
        AtomicInteger failures = new AtomicInteger(2);
        startRunner("flaky", handlerWith(new FlakyStorage(failures)), publishedHandler, cleanupHandler);

        long job = enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post), MediaJobs.PROCESS_OPTIONS);
        awaitState(job, "SUCCEEDED", WAIT);

        assertThat(attempts(job)).isEqualTo(3);
        assertThat(postStatus(post)).isEqualTo("PUBLISHED");
    }

    @Test
    void whenRetriesRunOutThePostFailsInsteadOfStayingProcessing() {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PROCESSING", media);
        startRunner("down", handlerWith(new FlakyStorage(new AtomicInteger(Integer.MAX_VALUE))));

        long job = enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post),
                MediaJobs.PROCESS_OPTIONS.withMaxAttempts(2));
        awaitState(job, "DEAD", WAIT);

        assertThat(jdbc.queryForMap("select status, failure_reason from posts where id = ?", post))
                .containsEntry("status", "FAILED")
                .containsEntry("failure_reason", ProcessPostMediaHandler.UNAVAILABLE);
    }

    @Test
    void runningTheJobTwiceProducesTheSameObjectsRowsAndOnePublication() throws Exception {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(1200, 900));
        long post = insertPost(author, "PROCESSING", media);

        IdempotentHandlerContract.assertIdempotent(processHandler, new JobContext(ids.next(), MediaJobs.PROCESS_POST_MEDIA, 1, 8),
                new MediaJobs.ProcessPostMedia(post),
                () -> List.of(keys(SharedMinio.BUCKET, "m/"),
                        jdbc.queryForList("select processing_state, width, height, blurhash, variants::text from media where id = ?", media),
                        jdbc.queryForList("select status, published_at from posts where id = ?", post),
                        jobCount(MediaJobs.POST_PUBLISHED, null)));

        assertThat(jobCount(MediaJobs.POST_PUBLISHED, null)).isEqualTo(1);
    }

    @Test
    void aPostDeletedWhileProcessingIsNeverPublishedAndItsOutputsGo() {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PROCESSING", media);
        // The author deletes the post (as the api does) after the outputs were uploaded.
        MediaStorage deletingStorage = new MediaStorage(SharedMinio.client(), storageProperties) {
            @Override
            public void putOutputIfAbsent(String key, byte[] webp) {
                super.putOutputIfAbsent(key, webp);
                jdbc.update("delete from posts where id = ?", post);
                jdbc.update("delete from media where id = ?", media);
            }
        };
        startRunner("racing", handlerWith(deletingStorage), publishedHandler, cleanupHandler);

        long job = enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post), MediaJobs.PROCESS_OPTIONS);
        awaitState(job, "SUCCEEDED", WAIT);
        await(WAIT, () -> jobCount(MediaJobs.CLEANUP, "SUCCEEDED") == 1);

        assertThat(jobCount(MediaJobs.POST_PUBLISHED, null)).isZero();
        assertThat(keys(SharedMinio.BUCKET, "m/")).isEmpty();
    }

    @Test
    void aPostDeletedBeforeItsJobRunsIsSkipped() throws Exception {
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PROCESSING", media);
        jdbc.update("delete from posts where id = ?", post);

        processHandler.handle(new JobContext(ids.next(), MediaJobs.PROCESS_POST_MEDIA, 1, 8), new MediaJobs.ProcessPostMedia(post));

        assertThat(keys(SharedMinio.BUCKET, "m/")).isEmpty();
        assertThat(jobCount(MediaJobs.POST_PUBLISHED, null)).isZero();
    }

    @Test
    void outputsSharedByAnotherPostSurviveTheFirstPostsCleanup() throws Exception {
        long author = insertUser();
        byte[] image = TestImages.jpeg(800, 600);
        long first = insertMedia(author, StorageProperties.UPLOADS, image);
        long second = insertMedia(author, StorageProperties.UPLOADS, image);
        long firstPost = insertPost(author, "PROCESSING", first);
        long secondPost = insertPost(author, "PROCESSING", second);
        for (long post : List.of(firstPost, secondPost)) {
            processHandler.handle(new JobContext(ids.next(), MediaJobs.PROCESS_POST_MEDIA, 1, 8), new MediaJobs.ProcessPostMedia(post));
        }
        String sha = jdbc.queryForObject("select encode(content_sha256, 'hex') from media where id = ?", String.class, first);
        assertThat(keys(SharedMinio.BUCKET, MediaKeys.outputPrefix(sha))).hasSize(3);

        deletePostAndCleanUp(firstPost, first, sha);
        assertThat(keys(SharedMinio.BUCKET, MediaKeys.outputPrefix(sha))).as("still used by the second post").hasSize(3);

        deletePostAndCleanUp(secondPost, second, sha);
        assertThat(keys(SharedMinio.BUCKET, MediaKeys.outputPrefix(sha))).isEmpty();
    }

    @Test
    void backfillAddsVariantsToPublishedPostsWithoutChangingThem() {
        long author = insertUser();
        // A Tier 1 post: published, its original public and served as uploaded.
        long media = insertMedia(author, StorageProperties.PUBLIC, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PUBLISHED", media);
        jdbc.update("update users set post_count = 1 where id = ?", author);
        startRunner("backfill", processHandler, publishedHandler, cleanupHandler);

        backfill.run();

        await(WAIT, () -> "PROCESSED".equals(jdbc.queryForObject("select processing_state from media where id = ?",
                String.class, media)));
        assertThat(postStatus(post)).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("select published_at from posts where id = ?", java.sql.Timestamp.class, post))
                .as("never published by the pipeline").isNull();
        assertThat(jobCount(MediaJobs.POST_PUBLISHED, null)).isZero();
        assertThat(jdbc.queryForObject("select post_count from users where id = ?", Integer.class, author)).isEqualTo(1);
        assertThat(backfill.status()).containsEntry("running", false);
    }

    @Test
    void theRequestTheProcessingAndThePublicationShareOneTrace() {
        spans.reset();
        long author = insertUser();
        long media = insertMedia(author, StorageProperties.UPLOADS, TestImages.jpeg(800, 600));
        long post = insertPost(author, "PROCESSING", media);
        startRunner("traced", processHandler, publishedHandler, cleanupHandler);

        Span request = tracer.spanBuilder().name("POST /api/v1/posts").kind(Span.Kind.SERVER).start();
        try (Tracer.SpanInScope scope = tracer.withSpan(request)) {
            enqueue(MediaJobs.PROCESS_POST_MEDIA, new MediaJobs.ProcessPostMedia(post), MediaJobs.PROCESS_OPTIONS);
        } finally {
            request.end();
        }
        // The job is marked SUCCEEDED inside its span, which ends just after: wait for the span itself.
        await(WAIT, () -> jobCount(MediaJobs.POST_PUBLISHED, "SUCCEEDED") == 1);
        await(WAIT, () -> {
            tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
            return spans.getFinishedSpanItems().stream()
                    .anyMatch(span -> span.getTraceId().equals(request.context().traceId())
                            && span.getName().equals("job " + MediaJobs.POST_PUBLISHED));
        });

        SpanData requestSpan = named(spans.getFinishedSpanItems(), "POST /api/v1/posts");
        // Spans of earlier tests may still arrive late, so look only inside this request's trace.
        List<SpanData> trace = spans.getFinishedSpanItems().stream()
                .filter(span -> span.getTraceId().equals(requestSpan.getTraceId()))
                .toList();
        SpanData process = named(trace, "job " + MediaJobs.PROCESS_POST_MEDIA);
        SpanData image = named(trace, "media.process");
        SpanData published = named(trace, "job " + MediaJobs.POST_PUBLISHED);
        assertThat(process.getParentSpanId()).isEqualTo(requestSpan.getSpanId());
        assertThat(image.getParentSpanId()).isEqualTo(process.getSpanId());
        assertThat(trace).filteredOn(span -> span.getParentSpanId().equals(image.getSpanId()))
                .extracting(SpanData::getName)
                .containsExactlyInAnyOrder("media.download", "media.render", "media.upload");
        assertThat(published.getParentSpanId()).isEqualTo(process.getSpanId());
        assertThat(named(trace, "feed.fanout").getParentSpanId()).isEqualTo(published.getSpanId());
    }

    /** Storage that fails downloads like an unreachable endpoint while {@code failures} lasts. */
    class FlakyStorage extends MediaStorage {
        private final AtomicInteger failures;

        FlakyStorage(AtomicInteger failures) {
            super(SharedMinio.client(), storageProperties);
            this.failures = failures;
        }

        @Override
        public String download(String location, String key, Path target) throws java.io.IOException, OriginalMissing {
            if (failures.getAndDecrement() > 0) {
                throw SdkClientException.create("Unable to execute HTTP request: Connection refused");
            }
            return super.download(location, key, target);
        }
    }

    private ProcessPostMediaHandler handlerWith(MediaStorage mediaStorage) {
        return new ProcessPostMediaHandler(jdbcClient, transactions,
                new MediaProcessor(pipeline, mediaStorage, jdbcClient, observations, processingProperties), publisher, queue);
    }

    /** What the api's post delete does, then the cleanup job it enqueues. */
    private void deletePostAndCleanUp(long post, long media, String sha) {
        jdbc.update("delete from posts where id = ?", post);
        jdbc.update("delete from media where id = ?", media);
        cleanupHandler.handle(new JobContext(ids.next(), MediaJobs.CLEANUP, 1, 10),
                new MediaJobs.Cleanup(List.of(), List.of(sha)));
    }

    private long insertUser() {
        long id = ids.next();
        jdbc.update("insert into users (id, username, email, password_hash, created_at, updated_at) "
                + "values (?, ?, ?, 'x', now(), now())", id, "u" + id, "u" + id + "@example.com");
        return id;
    }

    private long insertMedia(long owner, String location, byte[] bytes) {
        long id = ids.next();
        String key = MediaKeys.original(id);
        S3.putObject(request -> request.bucket(storageProperties.bucketFor(location)).key(key), RequestBody.fromBytes(bytes));
        jdbc.update("""
                insert into media (id, owner_id, status, content_type, declared_size, size_bytes, object_key,
                                   original_bucket, created_at, uploaded_at, attached_at)
                values (?, ?, 'UPLOADED', 'image/jpeg', ?, ?, ?, ?, now(), now(), now())""",
                id, owner, bytes.length, bytes.length, key, location);
        return id;
    }

    private long insertPost(long author, String status, long... media) {
        long id = ids.next();
        jdbc.update("insert into posts (id, author_id, caption, created_at, status) values (?, ?, '', now(), ?)",
                id, author, status);
        for (int i = 0; i < media.length; i++) {
            jdbc.update("insert into post_media (post_id, media_id, position) values (?, ?, ?)", id, media[i], i);
        }
        return id;
    }

    private String postStatus(long post) {
        return jdbc.queryForObject("select status from posts where id = ?", String.class, post);
    }

    /** {@code state} null: any state. */
    private int jobCount(String type, String state) {
        return state == null
                ? jdbc.queryForObject("select count(*) from jobs where type = ?", Integer.class, type)
                : jdbc.queryForObject("select count(*) from jobs where type = ? and state = ?", Integer.class, type, state);
    }

    private static List<String> keys(String bucket, String prefix) {
        return S3.listObjectsV2Paginator(request -> request.bucket(bucket).prefix(prefix)).contents().stream()
                .map(S3Object::key)
                .toList();
    }

    private static SpanData named(List<SpanData> spans, String name) {
        return spans.stream().filter(span -> span.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("No span " + name + " in " + spans.stream().map(SpanData::getName).toList()));
    }
}
