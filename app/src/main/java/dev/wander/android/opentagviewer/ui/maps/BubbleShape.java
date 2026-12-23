package dev.wander.android.opentagviewer.ui.maps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The outline of a card on its way into the tab bar, and out of it again: it closes up into a
 * bubble over its tab, a neck forms between the two, and the bar takes it in. The same path
 * backwards is a bubble coming off the bar and opening into the card.
 *
 * <p>Nothing of Android in it. Pixels throughout, with {@code dp} to size what is a matter of
 * looks. {@link #at} sets every field for one position; {@link SlidingPanelLayout} draws them.
 *
 * <p><b>The top of the card is always exactly where the finger puts it.</b> Everything else is a
 * function of how far along that is, so a drag, a throw and a reversal all go through the same
 * shapes.
 *
 * <p>Joined, the two are one shape: the smooth minimum of their distance fields, traced by
 * marching squares. That is what makes the neck, and nothing here has to know there is one.
 */
final class BubbleShape {
    /** How far along the bar takes the bubble in, or lets it go. */
    static final float SWALLOWED_AT = .86f;

    private static final float BUBBLE = 80;
    private static final float SMALLEST = 58;
    private static final float DIPS_IN = 46;
    private static final float NECK = 88;
    /** The share of it left at the very ends of the bar, and how far in it is whole again. */
    private static final float AT_THE_ENDS = .2f;
    private static final float FROM_THE_ENDS = 70;
    private static final float CELL = 5;
    /** Further than the smooth minimum can bulge, which is a quarter of {@link #NECK}. */
    private static final float MARGIN = 34;

    /** A rounded rectangle. */
    static final class Box {
        float x;
        float y;
        float w;
        float h;
        float r;

        void set(final float left, final float top, final float width, final float height, final float radius) {
            this.x = left;
            this.y = top;
            this.w = width;
            this.h = height;
            this.r = Math.min(radius, Math.min(width, height) / 2);
        }

        float middle() {
            return this.x + this.w / 2;
        }

        /** Distance to the edge: negative inside. */
        float distance(final float px, final float py) {
            final float dx = Math.abs(px - this.x - this.w / 2) - this.w / 2 + this.r;
            final float dy = Math.abs(py - this.y - this.h / 2) - this.h / 2 + this.r;
            final float ox = Math.max(dx, 0);
            final float oy = Math.max(dy, 0);
            return (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(dx, dy), 0) - this.r;
        }
    }

    /** The card, or what has become of it. */
    final Box card = new Box();
    /** The bar, give or take its wobble. */
    final Box bar = new Box();
    /** Whether the two are one shape, to be had from {@link #outline}. */
    boolean joined;
    /** 0 when each is lit as a panel of its own, 1 when both are lit as one. Reached before they join. */
    float litAsOne;
    /** What the card says, and the size of it against its own. */
    float content;
    float scale;
    float iconX;
    float iconY;
    float iconScale;
    float icon;
    /** How far the tab gives way upwards. */
    float lift;

    private float neck;
    private final float dp;
    private float[] field = new float[0];
    private int[] next = new int[0];
    private float[] pointX = new float[0];
    private float[] pointY = new float[0];

    BubbleShape(final float dp) {
        this.dp = dp;
    }

    /**
     * @param shown   the card fully up
     * @param tabs    the bar at rest
     * @param offset  how far down the card's top has been taken
     * @param tab     the middle of the tab it goes to
     * @param wobble  how far the bar is stretched sideways
     * @param iconAtX the middle of the card's icon, from the card's own corner
     * @param iconAtY likewise
     */
    void at(final Box shown, final Box tabs, final float offset, final float tab, final float wobble,
            final float iconAtX, final float iconAtY) {
        final float travel = tabs.y - shown.y;
        final float p = travel <= 0 ? 0 : clamp(offset / travel);
        final float top = shown.y + offset;

        this.bar.set(tabs.x - wobble * .9f, tabs.y + wobble * .45f,
                tabs.w + wobble * 1.8f, tabs.h - wobble * .9f, tabs.r);

        final float width = mix(shown.w, BUBBLE * this.dp, ease(0, .6f, p));
        final float middle = mix(shown.middle(), tab, ease(0, .66f, p));
        // The room left above the bar, or the height it is shrinking to: whichever is less, with
        // the change from one to the other rounded off
        final float room = travel * (1 - p) - (travel - shown.h) - 8 * this.dp * ease(.05f, .4f, p);
        final float wanted = mix(shown.h, width * 1.04f, ease(.08f, .55f, p));
        float height = -smoothMax(-room, -wanted, 30 * this.dp * ease(0, .12f, p));
        height = smoothMax(height, SMALLEST * this.dp, 24 * this.dp * ease(0, .12f, p));
        height = Math.min(height, tabs.y + DIPS_IN * this.dp - top);
        this.card.set(middle - width / 2, top, width, height,
                mix(shown.r, 60 * this.dp, ease(.15f, .55f, p)));

        this.neck = NECK * this.dp * ease(.42f, .68f, p) * (1 - ease(SWALLOWED_AT, 1, p));
        this.joined = p > .5f || this.neck >= this.dp;
        this.litAsOne = ease(.2f, .43f, p);

        this.scale = width / shown.w;
        this.content = 1 - ease(.05f, .32f, p);
        final float centred = ease(.18f, .46f, p);
        this.iconX = mix(this.card.x + iconAtX * this.scale, middle, centred);
        this.iconY = mix(top + iconAtY * this.scale, top + height / 2, centred);
        this.iconScale = Math.max(this.scale, .86f);
        this.icon = 1 - ease(.8f, .94f, p);
        this.lift = 5 * this.dp * ease(.6f, .85f, p) * (1 - ease(.9f, 1, p));
    }

    /** The edge of the two together, as closed loops of x, y, x, y… */
    List<float[]> outline() {
        final float cell = CELL * this.dp;
        final float margin = MARGIN * this.dp;
        final float k = Math.max(this.neck, this.dp);
        final float left = Math.min(this.card.x, this.bar.x) - margin;
        final float top = Math.min(this.card.y, this.bar.y) - margin;
        final float right = Math.max(this.card.x + this.card.w, this.bar.x + this.bar.w) + margin;
        final float bottom = Math.max(this.card.y + this.card.h, this.bar.y + this.bar.h) + margin;
        final int across = (int) Math.ceil((right - left) / cell) + 1;
        final int down = (int) Math.ceil((bottom - top) / cell) + 1;

        if (this.field.length < across * down) {
            this.field = new float[across * down];
            this.next = new int[across * down * 2];
            this.pointX = new float[across * down * 2];
            this.pointY = new float[across * down * 2];
        }
        for (int j = 0, at = 0; j < down; j++) {
            final float y = top + j * cell;
            // Only above: drawn together all round, the bar grows a belly under the bubble
            final float here = k * (1 - ease(this.bar.y + this.bar.h * .3f, this.bar.y + this.bar.h * .9f, y));
            for (int i = 0; i < across; i++, at++) {
                final float x = left + i * cell;
                // And less towards the bar's ends, or a bubble over the first tab or the last
                // pushes the end of the bar out into a corner
                final float inwards = Math.min(x - this.bar.x, this.bar.x + this.bar.w - x);
                this.field[at] = -smoothMax(-this.card.distance(x, y), -this.bar.distance(x, y),
                        here * mix(AT_THE_ENDS, 1, ease(0, FROM_THE_ENDS * this.dp, inwards)));
            }
        }

        // One point on each side of a cell that the edge crosses, numbered by that side, and for
        // each the one that comes after it with the inside kept to the same hand
        Arrays.fill(this.next, -1);
        for (int j = 0; j < down - 1; j++) {
            for (int i = 0; i < across - 1; i++) {
                this.crossCell(j * across + i, across);
            }
        }
        for (int j = 0, at = 0; j < down; j++) {
            for (int i = 0; i < across; i++, at++) {
                if (i + 1 < across && this.crosses(at, at + 1)) {
                    this.pointX[at * 2] = left + (i + this.where(at, at + 1)) * cell;
                    this.pointY[at * 2] = top + j * cell;
                }
                if (j + 1 < down && this.crosses(at, at + across)) {
                    this.pointX[at * 2 + 1] = left + i * cell;
                    this.pointY[at * 2 + 1] = top + (j + this.where(at, at + across)) * cell;
                }
            }
        }
        return this.loops(across * down * 2);
    }

    private boolean crosses(final int a, final int b) {
        return this.field[a] < 0 != this.field[b] < 0;
    }

    private float where(final int a, final int b) {
        return this.field[a] / (this.field[a] - this.field[b]);
    }

    private void crossCell(final int at, final int across) {
        final int t = at * 2;
        final int l = at * 2 + 1;
        final int r = (at + 1) * 2 + 1;
        final int b = (at + across) * 2;
        final int inside = (this.field[at] < 0 ? 1 : 0) | (this.field[at + 1] < 0 ? 2 : 0)
                | (this.field[at + across + 1] < 0 ? 4 : 0) | (this.field[at + across] < 0 ? 8 : 0);
        switch (inside) {
            case 1: this.next[l] = t; break;
            case 2: this.next[t] = r; break;
            case 3: this.next[l] = r; break;
            case 4: this.next[r] = b; break;
            case 5: this.next[l] = t; this.next[r] = b; break;
            case 6: this.next[t] = b; break;
            case 7: this.next[l] = b; break;
            case 8: this.next[b] = l; break;
            case 9: this.next[b] = t; break;
            case 10: this.next[t] = r; this.next[b] = l; break;
            case 11: this.next[b] = r; break;
            case 12: this.next[r] = l; break;
            case 13: this.next[r] = t; break;
            case 14: this.next[t] = l; break;
            default: break;
        }
    }

    private List<float[]> loops(final int sides) {
        final List<float[]> loops = new ArrayList<>(2);
        float[] loop = new float[256];
        for (int start = 0; start < sides; start++) {
            int count = 0;
            for (int at = start; this.next[at] >= 0; ) {
                if (count + 2 > loop.length) {
                    loop = Arrays.copyOf(loop, loop.length * 2);
                }
                loop[count++] = this.pointX[at];
                loop[count++] = this.pointY[at];
                final int then = this.next[at];
                this.next[at] = -1;
                at = then;
            }
            if (count > 4) {
                loops.add(Arrays.copyOf(loop, count));
            }
        }
        return loops;
    }

    private static float clamp(final float x) {
        return Math.min(1, Math.max(0, x));
    }

    static float mix(final float a, final float b, final float t) {
        return a + (b - a) * t;
    }

    /** 0 up to {@code from}, 1 past {@code to}, and no corner at either. */
    static float ease(final float from, final float to, final float x) {
        final float t = clamp((x - from) / (to - from));
        return t * t * (3 - 2 * t);
    }

    /** The larger, with the crossing between the two rounded over {@code k}. */
    private static float smoothMax(final float a, final float b, final float k) {
        final float h = k <= 0 ? 0 : Math.max(k - Math.abs(a - b), 0);
        return Math.max(a, b) + (h == 0 ? 0 : h * h / (4 * k));
    }
}
