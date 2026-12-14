package dev.instaclone.worker.media;

import dev.instaclone.common.media.MediaJobs;
import dev.instaclone.common.storage.MediaKeys;
import dev.instaclone.worker.jobs.JobContext;
import dev.instaclone.worker.jobs.JobHandler;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code media.cleanup}: deletes stored objects nothing needs any more, checking references at run
 * time (deletes are idempotent, so a repeated job is harmless).
 *
 * <ul>
 * <li>An original goes once no unprocessed media row points at it. Shared pool originals
 * (synthetic data) are never deleted.</li>
 * <li>Outputs of a content hash go once no media row has that hash: identical images in other
 * posts keep them.</li>
 * </ul>
 */
@Component
public class MediaCleanupHandler implements JobHandler<MediaJobs.Cleanup> {

    private final JdbcClient jdbc;
    private final MediaStorage storage;

    public MediaCleanupHandler(JdbcClient jdbc, MediaStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    @Override
    public String type() {
        return MediaJobs.CLEANUP;
    }

    @Override
    public Class<MediaJobs.Cleanup> payloadType() {
        return MediaJobs.Cleanup.class;
    }

    @Override
    public boolean transactional() {
        return false;
    }

    @Override
    public void handle(JobContext context, MediaJobs.Cleanup payload) {
        Map<String, List<String>> originalsByLocation = payload.originals().stream()
                .filter(original -> !MediaKeys.isShared(original.key()))
                .filter(original -> !stillNeeded(original.key()))
                .collect(Collectors.groupingBy(MediaJobs.StoredObject::location,
                        Collectors.mapping(MediaJobs.StoredObject::key, Collectors.toList())));
        originalsByLocation.forEach(storage::delete);
        for (String sha : payload.contentHashes()) {
            deleteOutputsIfUnused(jdbc, storage, sha);
        }
    }

    private boolean stillNeeded(String key) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM media WHERE object_key = :key AND processing_state = 'UNPROCESSED')")
                .param("key", key)
                .query(Boolean.class)
                .single();
    }

    /** Shared with the unattached-media sweep. */
    static void deleteOutputsIfUnused(JdbcClient jdbc, MediaStorage storage, String sha) {
        boolean used = jdbc.sql("SELECT EXISTS (SELECT 1 FROM media WHERE content_sha256 = decode(:sha, 'hex'))")
                .param("sha", sha)
                .query(Boolean.class)
                .single();
        if (!used) {
            storage.deleteOutputs(sha);
        }
    }
}
