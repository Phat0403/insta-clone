package dev.instaclone.worker.media.processing;

import app.photofox.vipsffm.VImage;
import app.photofox.vipsffm.Vips;
import app.photofox.vipsffm.VipsError;
import app.photofox.vipsffm.VipsOption;
import app.photofox.vipsffm.enums.VipsAccess;
import app.photofox.vipsffm.enums.VipsInterpretation;
import app.photofox.vipsffm.enums.VipsSize;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns an uploaded original into safe web images with libvips: the type is decided by the
 * content's magic bytes (never the declared type), dimensions are read from the header and
 * anything over 40 megapixels is rejected before decoding, then the image is auto-oriented,
 * stripped of all metadata and saved as a WebP master (at most 1440 px on the long edge) plus
 * 1080, 640 and 320 px wide WebP variants, never upscaled. libvips' untrusted loaders stay
 * blocked (vips-ffm's default), and only the loader matching the sniffed type is used.
 */
public final class ImagePipeline {

    /** Bump when settings change: output keys include it, so new settings never reuse old objects. */
    public static final int VERSION = 1;
    public static final long MAX_PIXELS = 40_000_000L;
    public static final int MASTER_EDGE = 1440;
    public static final int[] WIDTHS = {1080, 640, 320};
    static final int MASTER_QUALITY = 82;
    static final int VARIANT_QUALITY = 80;
    /** Blurhash is computed on a tiny copy: the result only has 4 x 3 components anyway. */
    static final int BLURHASH_EDGE = 32;

    public enum Format {
        JPEG, PNG, WEBP
    }

    /** Why an image was refused; the message is shown to the post's author. */
    public enum Reason {
        UNSUPPORTED_TYPE("This file is not a JPEG, PNG or WebP image."),
        TOO_LARGE("This image is larger than 40 megapixels."),
        UNREADABLE("This image could not be read.");

        public final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    public static final class Rejected extends Exception {
        public final Reason reason;

        public Rejected(Reason reason, String detail) {
            super(reason + ": " + detail);
            this.reason = reason;
        }
    }

    /** {@code name}: {@code master}, {@code w1080}, {@code w640} or {@code w320}. */
    public record Rendition(String name, int width, int height, byte[] webp) {
    }

    /** {@code width}/{@code height}: of the upright (oriented) original. */
    public record Result(Format format, int width, int height, String blurhash, List<Rendition> renditions) {
    }

    static {
        // Many different images, each processed once: the operation cache would only hold memory.
        Vips.disableOperationCache();
    }

    public Result process(Path original) throws Rejected, IOException {
        Format format = sniff(original);
        Result[] result = new Result[1];
        Rejected[] rejected = new Rejected[1];
        try {
            Vips.run(arena -> {
                try {
                    result[0] = render(arena, original.toAbsolutePath().toString(), format);
                } catch (Rejected e) {
                    rejected[0] = e;
                }
            });
        } catch (VipsError e) {
            throw new Rejected(Reason.UNREADABLE, e.getMessage());
        }
        if (rejected[0] != null) {
            throw rejected[0];
        }
        return result[0];
    }

    /** The format from the first bytes; anything else is rejected whatever its name or declared type. */
    public static Format sniff(Path file) throws IOException, Rejected {
        byte[] head = new byte[12];
        int read;
        try (InputStream in = Files.newInputStream(file)) {
            read = in.readNBytes(head, 0, head.length);
        }
        if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return Format.JPEG;
        }
        if (read >= 8 && Arrays.equals(Arrays.copyOf(head, 8),
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})) {
            return Format.PNG;
        }
        if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return Format.WEBP;
        }
        throw new Rejected(Reason.UNSUPPORTED_TYPE, "unrecognised content");
    }

    private static Result render(Arena arena, String path, Format format) throws Rejected {
        // Loading is lazy: this reads the header only, so the size check happens before any decode.
        VipsOption sequential = VipsOption.Enum("access", VipsAccess.ACCESS_SEQUENTIAL);
        VImage header = switch (format) {
            case JPEG -> VImage.jpegload(arena, path, sequential);
            case PNG -> VImage.pngload(arena, path, sequential);
            case WEBP -> VImage.webpload(arena, path, sequential);
        };
        long width = header.getWidth();
        long height = header.getHeight();
        if (width * height > MAX_PIXELS) {
            throw new Rejected(Reason.TOO_LARGE, width + " x " + height);
        }
        boolean sideways = orientation(header) >= 5;
        int uprightWidth = (int) (sideways ? height : width);
        int uprightHeight = (int) (sideways ? width : height);

        List<Rendition> renditions = new ArrayList<>(1 + WIDTHS.length);
        renditions.add(save("master", thumbnail(arena, path, MASTER_EDGE, MASTER_EDGE), MASTER_QUALITY));
        for (int target : WIDTHS) {
            if (target <= uprightWidth) {
                renditions.add(save("w" + target, thumbnail(arena, path, target, 1_000_000), VARIANT_QUALITY));
            }
        }
        return new Result(format, uprightWidth, uprightHeight, blurhash(arena, path), renditions);
    }

    /** Shrink-on-load thumbnail inside a width x height box, auto-rotated, never enlarged, in sRGB. */
    private static VImage thumbnail(Arena arena, String path, int width, int height) {
        return VImage.thumbnail(arena, path, width,
                VipsOption.Int("height", height),
                VipsOption.Enum("size", VipsSize.SIZE_DOWN),
                VipsOption.Boolean("auto-rotate", true));
    }

    private static Rendition save(String name, VImage image, int quality) {
        byte[] webp = image.webpsaveBuffer(VipsOption.Int("Q", quality), VipsOption.Boolean("strip", true)).getBytes();
        return new Rendition(name, image.getWidth(), image.getHeight(), webp);
    }

    private static String blurhash(Arena arena, String path) {
        VImage small = thumbnail(arena, path, BLURHASH_EDGE, BLURHASH_EDGE)
                .colourspace(VipsInterpretation.INTERPRETATION_sRGB);
        if (small.hasAlpha()) {
            small = small.flatten(VipsOption.ArrayDouble("background", List.of(255.0, 255.0, 255.0)));
        }
        byte[] pixels = small.writeToMemory().toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
        return Blurhash.encode(pixels, small.getWidth(), small.getHeight(), 4, 3);
    }

    private static int orientation(VImage image) {
        try {
            Integer value = image.getInt("orientation");
            return value == null ? 1 : value;
        } catch (RuntimeException e) {
            return 1;
        }
    }
}
