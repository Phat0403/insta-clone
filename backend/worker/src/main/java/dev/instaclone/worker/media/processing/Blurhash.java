package dev.instaclone.worker.media.processing;

/**
 * BlurHash encoder (https://blurha.sh, the reference algorithm): a short string the web client
 * decodes into a blurred placeholder while the image loads.
 */
public final class Blurhash {

    private static final String ALPHABET =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";

    private Blurhash() {
    }

    /** {@code rgb}: 3 bytes per pixel, row by row. Components: 1 to 9 in each direction. */
    public static String encode(byte[] rgb, int width, int height, int componentsX, int componentsY) {
        if (componentsX < 1 || componentsX > 9 || componentsY < 1 || componentsY > 9) {
            throw new IllegalArgumentException("Components must be 1 to 9");
        }
        if (rgb.length < width * height * 3) {
            throw new IllegalArgumentException("Expected " + width * height * 3 + " bytes of RGB");
        }
        double[][] factors = new double[componentsX * componentsY][];
        for (int y = 0; y < componentsY; y++) {
            for (int x = 0; x < componentsX; x++) {
                factors[y * componentsX + x] = factor(rgb, width, height, x, y);
            }
        }
        double[] dc = factors[0];
        StringBuilder hash = new StringBuilder();
        hash.append(base83(componentsX - 1 + (componentsY - 1) * 9, 1));

        double maximum = 1;
        if (factors.length > 1) {
            double actualMax = 0;
            for (int i = 1; i < factors.length; i++) {
                for (double v : factors[i]) {
                    actualMax = Math.max(actualMax, Math.abs(v));
                }
            }
            int quantised = (int) Math.max(0, Math.min(82, Math.floor(actualMax * 166 - 0.5)));
            maximum = (quantised + 1) / 166.0;
            hash.append(base83(quantised, 1));
        } else {
            hash.append(base83(0, 1));
        }
        hash.append(base83(encodeDc(dc), 4));
        for (int i = 1; i < factors.length; i++) {
            hash.append(base83(encodeAc(factors[i], maximum), 2));
        }
        return hash.toString();
    }

    private static double[] factor(byte[] rgb, int width, int height, int cx, int cy) {
        double r = 0;
        double g = 0;
        double b = 0;
        double normalisation = (cx == 0 && cy == 0) ? 1 : 2;
        for (int y = 0; y < height; y++) {
            double basisY = Math.cos(Math.PI * cy * y / height);
            for (int x = 0; x < width; x++) {
                double basis = normalisation * Math.cos(Math.PI * cx * x / width) * basisY;
                int i = 3 * (y * width + x);
                r += basis * toLinear(rgb[i] & 0xFF);
                g += basis * toLinear(rgb[i + 1] & 0xFF);
                b += basis * toLinear(rgb[i + 2] & 0xFF);
            }
        }
        double scale = 1.0 / (width * height);
        return new double[] {r * scale, g * scale, b * scale};
    }

    private static int encodeDc(double[] value) {
        return (toSrgb(value[0]) << 16) + (toSrgb(value[1]) << 8) + toSrgb(value[2]);
    }

    private static int encodeAc(double[] value, double maximum) {
        int r = quantise(value[0] / maximum);
        int g = quantise(value[1] / maximum);
        int b = quantise(value[2] / maximum);
        return r * 19 * 19 + g * 19 + b;
    }

    private static int quantise(double value) {
        return (int) Math.max(0, Math.min(18, Math.floor(Math.copySign(Math.pow(Math.abs(value), 0.5), value) * 9 + 9.5)));
    }

    private static double toLinear(int value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int toSrgb(double value) {
        double v = Math.max(0, Math.min(1, value));
        return v <= 0.0031308 ? (int) (v * 12.92 * 255 + 0.5) : (int) ((1.055 * Math.pow(v, 1 / 2.4) - 0.055) * 255 + 0.5);
    }

    private static String base83(int value, int length) {
        char[] out = new char[length];
        for (int i = 1; i <= length; i++) {
            int digit = (value / (int) Math.pow(83, length - i)) % 83;
            out[i - 1] = ALPHABET.charAt(digit);
        }
        return new String(out);
    }
}
