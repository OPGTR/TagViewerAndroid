package dev.wander.android.opentagviewer.ui.maps;

/**
 * Turns the colours of OpenStreetMap's standard tiles into a dark map.
 *
 * <p><b>Not an inversion.</b> There is no keyless dark tile server (see {@link OsmMapProvider}),
 * and the usual workaround, inverting the light tiles with a {@code ColorMatrix}, draws roads
 * darker than the land they cross: on these tiles roads are white and land is almost white, so
 * any straight-line mapping that makes land dark makes roads darker still. This maps brightness
 * through a curve instead, with the last few percent - land to road - bent back upwards, and
 * gives water and green areas a colour of their own.
 *
 * <p>Free of Android types, so the mapping is tested on the JVM.
 */
final class DarkTileColours {
    private DarkTileColours() {
    }

    /** Brightness in, brightness out. Text is dark on the tiles and light here. */
    private static final float[] IN = {0f, .35f, .55f, .75f, .84f, .90f, .94f, .965f, 1f};
    private static final float[] OUT = {.80f, .62f, .42f, .215f, .135f, .10f, .082f, .12f, .235f};

    private static final float[] WATER = {.098f, .150f, .205f};
    private static final float[] GREEN = {.088f, .122f, .100f};

    /** One opaque pixel. The alpha of {@code argb} is kept. */
    static int recolour(final int argb) {
        final float r = ((argb >> 16) & 0xFF) / 255f;
        final float g = ((argb >> 8) & 0xFF) / 255f;
        final float b = (argb & 0xFF) / 255f;
        final float light = .299f * r + .587f * g + .114f * b;
        final float spread = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));

        final float cool = clamp((b - r) / .10f) * clamp((b - g + .02f) / .04f);
        final float green = clamp((g - Math.max(r, b) - .015f) / .05f) * (1 - cool);
        // Yellow, orange and red roads: lifted, or a main road would sink into the land
        final float warm = clamp((r - b) / .10f) * clamp((r - g + .08f) / .08f) * (1 - cool) * (1 - green);

        final float y = curve(light) + warm * Math.min(.5f, Math.max(0, spread - .10f)) * .75f;
        // Light areas are fills; darker ones are lines and labels, which keep a hint of colour
        final float fill = clamp((light - .62f) / .14f);

        float outR = y * .96f;
        float outG = y * .98f;
        float outB = y * 1.06f;

        final float water = cool * fill;
        outR = mix(outR, WATER[0], water);
        outG = mix(outG, WATER[1], water);
        outB = mix(outB, WATER[2], water);
        final float park = green * fill;
        outR = mix(outR, GREEN[0], park);
        outG = mix(outG, GREEN[1], park);
        outB = mix(outB, GREEN[2], park);
        final float coolLine = cool * (1 - fill) * .5f;
        outR = mix(outR, y * .75f, coolLine);
        outG = mix(outG, y * .95f, coolLine);
        outB = mix(outB, y * 1.25f, coolLine);
        final float greenLine = green * (1 - fill) * .5f;
        outR = mix(outR, y * .8f, greenLine);
        outG = mix(outG, y * 1.1f, greenLine);
        outB = mix(outB, y * .85f, greenLine);

        return (argb & 0xFF000000) | (byteOf(outR) << 16) | (byteOf(outG) << 8) | byteOf(outB);
    }

    /** A whole tile, in place. Neighbouring pixels are mostly equal, so the last answer is reused. */
    static void recolour(final int[] pixels) {
        int lastIn = 0;
        int lastOut = recolour(0);
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] != lastIn) {
                lastIn = pixels[i];
                lastOut = recolour(lastIn);
            }
            pixels[i] = lastOut;
        }
    }

    private static float curve(final float x) {
        for (int i = 1; i < IN.length; i++) {
            if (x <= IN[i]) {
                return mix(OUT[i - 1], OUT[i], (x - IN[i - 1]) / (IN[i] - IN[i - 1]));
            }
        }
        return OUT[OUT.length - 1];
    }

    private static float mix(final float a, final float b, final float share) {
        return a + (b - a) * share;
    }

    private static float clamp(final float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static int byteOf(final float v) {
        return Math.round(clamp(v) * 255);
    }
}
