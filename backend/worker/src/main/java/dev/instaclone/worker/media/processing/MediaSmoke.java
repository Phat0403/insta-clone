package dev.instaclone.worker.media.processing;

import app.photofox.vipsffm.VImage;
import app.photofox.vipsffm.Vips;
import app.photofox.vipsffm.VipsOption;
import app.photofox.vipsffm.enums.VipsBandFormat;
import app.photofox.vipsffm.enums.VipsDirection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Smoke check that libvips works inside the worker image (run by CI against the built image):
 * creates a 4000 x 3000 (12 MP) JPEG, runs the pipeline on it, prints the renditions, the time
 * and the process's peak resident memory, and exits non-zero on any problem.
 *
 * <pre>java --enable-native-access=ALL-UNNAMED -Dloader.main=dev.instaclone.worker.media.processing.MediaSmoke \
 *     -cp app.jar org.springframework.boot.loader.launch.PropertiesLauncher</pre>
 */
public final class MediaSmoke {

    private MediaSmoke() {
    }

    public static void main(String[] args) throws Exception {
        Path input = Files.createTempFile("smoke", ".jpg");
        Vips.run(arena -> {
            // Smooth noise looks enough like a photo to make the encoders work.
            VImage noise = VImage.gaussnoise(arena, 4000, 3000, VipsOption.Double("sigma", 60.0))
                    .cast(VipsBandFormat.FORMAT_UCHAR);
            VImage colour = VImage.bandjoin(arena, List.of(noise, noise.flip(VipsDirection.DIRECTION_VERTICAL),
                    noise.flip(VipsDirection.DIRECTION_HORIZONTAL)));
            colour.jpegsave(input.toString(), VipsOption.Int("Q", 90));
        });
        long start = System.nanoTime();
        ImagePipeline.Result result = new ImagePipeline().process(input);
        double seconds = (System.nanoTime() - start) / 1e9;
        System.out.printf("input %d bytes, %d x %d %s%n", Files.size(input), result.width(), result.height(),
                result.format());
        for (ImagePipeline.Rendition r : result.renditions()) {
            System.out.printf("  %-6s %4d x %4d %8d bytes%n", r.name(), r.width(), r.height(), r.webp().length);
        }
        System.out.printf("blurhash %s%n", result.blurhash());
        System.out.printf("time %.2f s, peak RSS %s%n", seconds, peakRss());
        Files.delete(input);
        if (result.renditions().size() != 4 || result.renditions().getLast().width() != 320) {
            System.err.println("unexpected renditions");
            System.exit(1);
        }
    }

    /** VmHWM from /proc on Linux (the container); "n/a" elsewhere. */
    private static String peakRss() {
        try {
            return Files.readAllLines(Path.of("/proc/self/status")).stream()
                    .filter(line -> line.startsWith("VmHWM:"))
                    .map(line -> line.substring(6).trim())
                    .findFirst().orElse("n/a");
        } catch (Exception e) {
            return "n/a";
        }
    }
}
