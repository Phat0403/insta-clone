package dev.instaclone.api.media;

import dev.instaclone.common.storage.StorageProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * How a media row is shown to clients. Processed images are served from their WebP outputs:
 * {@code url} is the master and {@code variants} lists every output with its width, for
 * {@code srcset}. Images from before processing existed (and the synthetic pool) are served as
 * uploaded until the backfill reaches them. Post uploads that are not processed yet are private,
 * so they have no URL at all.
 */
@Component
public class MediaImages {

    /** The columns {@link #read} maps, from a {@code media} table aliased {@code m}. */
    public static final String COLUMNS =
            "m.object_key, m.original_bucket, m.processing_state, m.width, m.height, m.blurhash, m.variants";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MediaProperties media;

    public MediaImages(MediaProperties media) {
        this.media = media;
    }

    public Image read(ResultSet rs) throws SQLException {
        String variantsJson = rs.getString("variants");
        if ("PROCESSED".equals(rs.getString("processing_state")) && variantsJson != null) {
            List<Variant> variants = new ArrayList<>(4);
            String master = null;
            for (JsonNode output : JSON.readTree(variantsJson)) {
                String url = media.publicUrl(output.get("key").asString());
                variants.add(new Variant(output.get("width").asInt(), url));
                if ("master".equals(output.get("name").asString())) {
                    master = url;
                }
            }
            variants.sort(Comparator.comparingInt(Variant::width));
            return new Image(master, (Integer) rs.getObject("width"), (Integer) rs.getObject("height"),
                    rs.getString("blurhash"), List.copyOf(variants));
        }
        String url = StorageProperties.PUBLIC.equals(rs.getString("original_bucket"))
                ? media.publicUrl(rs.getString("object_key"))
                : null;
        return new Image(url, null, null, null, List.of());
    }

    /** {@code url}: null while a private upload is processed or after it was rejected. */
    public record Image(String url, Integer width, Integer height, String blurhash, List<Variant> variants) {

        /** The smallest output at least {@code width} wide, else the largest, else {@code url}. */
        public String urlAtLeast(int width) {
            for (Variant variant : variants) {
                if (variant.width() >= width) {
                    return variant.url();
                }
            }
            return variants.isEmpty() ? url : variants.getLast().url();
        }
    }

    @Schema(name = "ImageVariant", requiredProperties = {"width", "url"})
    public record Variant(int width, String url) {
    }
}
