package dev.instaclone.worker.media.processing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImagePipelineTest {

    final ImagePipeline pipeline = new ImagePipeline();

    @TempDir
    Path dir;

    @Test
    void aLargePhotoGetsACappedMasterAndThreeVariants() throws Exception {
        ImagePipeline.Result result = pipeline.process(file("big.jpg", TestImages.jpeg(4000, 3000)));

        assertThat(result.format()).isEqualTo(ImagePipeline.Format.JPEG);
        assertThat(result.width()).isEqualTo(4000);
        assertThat(result.height()).isEqualTo(3000);
        assertThat(sizes(result)).containsExactly("master 1440x1080", "w1080 1080x810", "w640 640x480", "w320 320x240");
        assertThat(result.renditions()).allMatch(r -> isWebp(r.webp()));
    }

    @Test
    void aSmallPhotoIsNeverUpscaled() throws Exception {
        ImagePipeline.Result result = pipeline.process(file("small.png", TestImages.png(700, 500)));

        assertThat(result.format()).isEqualTo(ImagePipeline.Format.PNG);
        assertThat(sizes(result)).containsExactly("master 700x500", "w640 640x457", "w320 320x229");
    }

    @Test
    void aRotatedPhoneShotComesOutUprightWithoutAnyMetadata() throws Exception {
        byte[] phone = TestImages.withOrientationAndGps(TestImages.jpeg(4000, 3000), 6);
        assertThat(directories(phone)).anyMatch(name -> name.contains("GPS"));

        ImagePipeline.Result result = pipeline.process(file("phone.jpg", phone));

        assertThat(result.width()).isEqualTo(3000);
        assertThat(result.height()).isEqualTo(4000);
        assertThat(sizes(result)).containsExactly("master 1080x1440", "w1080 1080x1440", "w640 640x853", "w320 320x427");
        for (ImagePipeline.Rendition rendition : result.renditions()) {
            assertThat(directories(rendition.webp())).as(rendition.name())
                    .noneMatch(name -> name.contains("Exif") || name.contains("GPS") || name.contains("XMP")
                            || name.contains("IPTC"));
        }
    }

    @Test
    void theTypeComesFromTheContentNotTheName() throws Exception {
        Path pdfNamedJpeg = file("invoice.jpg", "%PDF-1.4\n1 0 obj << >> endobj\n".getBytes(StandardCharsets.US_ASCII));
        Path pngNamedJpeg = file("photo.jpg", TestImages.png(400, 300));

        assertThatThrownBy(() -> pipeline.process(pdfNamedJpeg)).isInstanceOf(ImagePipeline.Rejected.class)
                .extracting(e -> ((ImagePipeline.Rejected) e).reason).isEqualTo(ImagePipeline.Reason.UNSUPPORTED_TYPE);
        assertThat(pipeline.process(pngNamedJpeg).format()).isEqualTo(ImagePipeline.Format.PNG);
    }

    @Test
    void aDecompressionBombIsRejectedFromItsHeaderAlone() throws Exception {
        byte[] bomb = TestImages.claimingSize(TestImages.jpeg(64, 64), 20_000, 20_000);
        Path file = file("bomb.jpg", bomb);

        long start = System.nanoTime();
        assertThatThrownBy(() -> pipeline.process(file)).isInstanceOf(ImagePipeline.Rejected.class)
                .extracting(e -> ((ImagePipeline.Rejected) e).reason).isEqualTo(ImagePipeline.Reason.TOO_LARGE);
        // Decoding 400 megapixels would take seconds and over a gigabyte; the header check takes milliseconds.
        assertThat((System.nanoTime() - start) / 1e6).isLessThan(500);
        assertThat(bomb.length).isLessThan(5_000);
    }

    @Test
    void aBrokenImageIsUnreadable() throws Exception {
        byte[] truncated = java.util.Arrays.copyOf(TestImages.jpeg(400, 300), 600);

        assertThatThrownBy(() -> pipeline.process(file("broken.jpg", truncated)))
                .isInstanceOf(ImagePipeline.Rejected.class)
                .extracting(e -> ((ImagePipeline.Rejected) e).reason).isEqualTo(ImagePipeline.Reason.UNREADABLE);
    }

    @Test
    void theBlurhashHasFourByThreeComponentsAndIsStable() throws Exception {
        Path photo = file("photo.jpg", TestImages.jpeg(800, 600));

        String first = pipeline.process(photo).blurhash();
        String second = pipeline.process(photo).blurhash();

        assertThat(first).isEqualTo(second).hasSize(4 + 2 * 4 * 3);
        // Size flag (4 - 1) + (3 - 1) * 9 = 21, the 22nd base-83 digit.
        assertThat(first.charAt(0)).isEqualTo('L');
    }

    private Path file(String name, byte[] bytes) throws Exception {
        return Files.write(dir.resolve(name), bytes);
    }

    private static List<String> sizes(ImagePipeline.Result result) {
        return result.renditions().stream().map(r -> r.name() + " " + r.width() + "x" + r.height()).toList();
    }

    private static boolean isWebp(byte[] bytes) {
        return new String(bytes, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                && new String(bytes, 8, 4, StandardCharsets.US_ASCII).equals("WEBP");
    }

    private static List<String> directories(byte[] image) throws Exception {
        Metadata metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(image));
        List<String> names = new ArrayList<>();
        for (Directory directory : metadata.getDirectories()) {
            if (directory.getTagCount() > 0) {
                names.add(directory.getName());
            }
        }
        return names;
    }
}
