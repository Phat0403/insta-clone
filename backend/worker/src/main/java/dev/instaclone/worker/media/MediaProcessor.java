package dev.instaclone.worker.media;

import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.worker.media.processing.ImagePipeline;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Processes one image: download the original (hashing it), render the outputs with libvips, upload
 * them under content-addressed keys. Writes nothing to Postgres; the handler records the result.
 * Each image is an observation {@code media.process} (a span in the job's trace, and a timer) with
 * {@code media.download}, {@code media.render} and {@code media.upload} inside it.
 */
@Component
public class MediaProcessor {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ImagePipeline pipeline;
    private final MediaStorage storage;
    private final JdbcClient jdbc;
    private final ObservationRegistry observations;
    private final Semaphore rendering;

    public MediaProcessor(ImagePipeline pipeline, MediaStorage storage, JdbcClient jdbc,
            ObservationRegistry observations, MediaProcessingProperties properties) {
        this.pipeline = pipeline;
        this.storage = storage;
        this.jdbc = jdbc;
        this.observations = observations;
        this.rendering = new Semaphore(properties.concurrency());
    }

    /** {@code location}: {@code media.original_bucket}. */
    public record Media(long id, String objectKey, String location) {
    }

    /** {@code variantsJson}: what {@code media.variants} stores. */
    public record Processed(String sha256Hex, int width, int height, String blurhash, String variantsJson) {
    }

    /**
     * Throws {@link ImagePipeline.Rejected} for an image that can never be processed and
     * {@link MediaStorage.OriginalMissing} when the original is gone; anything else is transient.
     */
    public Processed process(Media media) throws Exception {
        Optional<Processed> earlier = processedElsewhere(media);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        return Observation.createNotStarted("media.process", observations)
                .highCardinalityKeyValue("media.id", Long.toString(media.id()))
                .observeChecked(() -> {
                    Path original = Files.createTempFile("original-" + media.id() + "-", ".bin");
                    try {
                        String sha = observe("media.download",
                                () -> storage.download(media.location(), media.objectKey(), original));
                        ImagePipeline.Result result = observe("media.render", () -> render(original));
                        return observe("media.upload", () -> upload(sha, result));
                    } finally {
                        Files.deleteIfExists(original);
                    }
                });
    }

    /**
     * Rows sharing an object (the synthetic image pool) have identical bytes: the first processed
     * one's outputs serve all of them, so the rest skip download and decode.
     */
    private Optional<Processed> processedElsewhere(Media media) {
        if (!MediaKeys.isShared(media.objectKey())) {
            return Optional.empty();
        }
        return jdbc.sql("""
                SELECT encode(content_sha256, 'hex') AS sha, width, height, blurhash, variants::text AS variants
                FROM media WHERE object_key = :key AND processing_state = 'PROCESSED' AND id <> :id
                LIMIT 1""")
                .param("key", media.objectKey())
                .param("id", media.id())
                .query((rs, i) -> new Processed(rs.getString("sha"), rs.getInt("width"), rs.getInt("height"),
                        rs.getString("blurhash"), rs.getString("variants")))
                .optional();
    }

    private ImagePipeline.Result render(Path original) throws ImagePipeline.Rejected, IOException, InterruptedException {
        rendering.acquire();
        try {
            return pipeline.process(original);
        } finally {
            rendering.release();
        }
    }

    private Processed upload(String sha, ImagePipeline.Result result) {
        List<Map<String, Object>> variants = new ArrayList<>(result.renditions().size());
        for (ImagePipeline.Rendition rendition : result.renditions()) {
            String key = MediaKeys.output(sha, ImagePipeline.VERSION, rendition.name());
            storage.putOutputIfAbsent(key, rendition.webp());
            Map<String, Object> variant = new LinkedHashMap<>();
            variant.put("name", rendition.name());
            variant.put("width", rendition.width());
            variant.put("height", rendition.height());
            variant.put("key", key);
            variants.add(variant);
        }
        return new Processed(sha, result.width(), result.height(), result.blurhash(), JSON.writeValueAsString(variants));
    }

    private <T> T observe(String name, Observation.CheckedCallable<T, Exception> work) throws Exception {
        return Observation.createNotStarted(name, observations).observeChecked(work);
    }
}
