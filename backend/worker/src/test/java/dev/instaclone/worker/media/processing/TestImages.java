package dev.instaclone.worker.media.processing;

import app.photofox.vipsffm.VImage;
import app.photofox.vipsffm.Vips;
import app.photofox.vipsffm.VipsOption;
import app.photofox.vipsffm.enums.VipsBandFormat;
import app.photofox.vipsffm.enums.VipsDirection;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Test images made with libvips, plus hand-built EXIF, so no binary fixtures are needed. */
public final class TestImages {

    private TestImages() {
    }

    public static byte[] jpeg(int width, int height) {
        byte[][] out = new byte[1][];
        Vips.run(arena -> out[0] = photo(arena, width, height).jpegsaveBuffer(VipsOption.Int("Q", 85),
                VipsOption.Boolean("strip", true)).getBytes());
        return out[0];
    }

    public static byte[] png(int width, int height) {
        byte[][] out = new byte[1][];
        Vips.run(arena -> out[0] = photo(arena, width, height).pngsaveBuffer().getBytes());
        return out[0];
    }

    private static VImage photo(java.lang.foreign.Arena arena, int width, int height) {
        VImage noise = VImage.gaussnoise(arena, width, height, VipsOption.Double("sigma", 60.0))
                .cast(VipsBandFormat.FORMAT_UCHAR);
        return VImage.bandjoin(arena, List.of(noise, noise.flip(VipsDirection.DIRECTION_VERTICAL),
                noise.flip(VipsDirection.DIRECTION_HORIZONTAL)));
    }

    /**
     * Inserts an EXIF APP1 segment right after the JPEG's SOI: IFD0 with the orientation tag and a
     * GPS IFD with latitude N 10 45' 30" (what a phone writes for its location).
     */
    public static byte[] withOrientationAndGps(byte[] jpeg, int orientation) {
        ByteBuffer tiff = ByteBuffer.allocate(100).order(ByteOrder.LITTLE_ENDIAN);
        tiff.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        // IFD0 at 8: 2 entries.
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        int gpsIfd = 8 + 2 + 2 * 12 + 4;
        tiff.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(gpsIfd);
        tiff.putInt(0);
        // GPS IFD: latitude ref "N" and latitude as three rationals.
        int rationals = gpsIfd + 2 + 2 * 12 + 4;
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0001).putShort((short) 2).putInt(2).put((byte) 'N').put((byte) 0).putShort((short) 0);
        tiff.putShort((short) 0x0002).putShort((short) 5).putInt(3).putInt(rationals);
        tiff.putInt(0);
        tiff.putInt(10).putInt(1).putInt(45).putInt(1).putInt(30).putInt(1);
        byte[] tiffBytes = java.util.Arrays.copyOf(tiff.array(), tiff.position());

        byte[] header = "Exif\0\0".getBytes(StandardCharsets.ISO_8859_1);
        int length = 2 + header.length + tiffBytes.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write(length >> 8);
        out.write(length & 0xFF);
        out.writeBytes(header);
        out.writeBytes(tiffBytes);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /** A small valid JPEG whose frame header claims {@code width} x {@code height} pixels. */
    public static byte[] claimingSize(byte[] jpeg, int width, int height) {
        byte[] patched = jpeg.clone();
        for (int i = 2; i < patched.length - 9; i++) {
            int marker = patched[i + 1] & 0xFF;
            if ((patched[i] & 0xFF) == 0xFF && (marker == 0xC0 || marker == 0xC2)) {
                patched[i + 5] = (byte) (height >> 8);
                patched[i + 6] = (byte) height;
                patched[i + 7] = (byte) (width >> 8);
                patched[i + 8] = (byte) width;
                return patched;
            }
        }
        throw new IllegalStateException("No SOF marker");
    }
}
