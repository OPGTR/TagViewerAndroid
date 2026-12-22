package dev.wander.android.opentagviewer.ui.glass;

/** A plain box blur over opaque ARGB pixels, edges repeated. For pictures a few thousand pixels big. */
final class BoxBlur {
    private BoxBlur() {
    }

    static void blur(final int[] pixels, final int[] scratch, final int width, final int height, final int radius) {
        pass(pixels, scratch, width, height, radius, 1, width);
        pass(scratch, pixels, height, width, radius, width, 1);
    }

    /** One direction: {@code along} steps within a line of {@code length}, {@code across} between lines. */
    private static void pass(final int[] from, final int[] to, final int length, final int lines,
                             final int radius, final int along, final int across) {
        final int count = 2 * radius + 1;
        for (int line = 0; line < lines; line++) {
            final int start = line * across;
            for (int i = 0; i < length; i++) {
                int r = 0;
                int g = 0;
                int b = 0;
                for (int k = -radius; k <= radius; k++) {
                    final int p = from[start + Math.max(0, Math.min(length - 1, i + k)) * along];
                    r += (p >> 16) & 0xFF;
                    g += (p >> 8) & 0xFF;
                    b += p & 0xFF;
                }
                to[start + i * along] = 0xFF000000 | (r / count) << 16 | (g / count) << 8 | (b / count);
            }
        }
    }
}
