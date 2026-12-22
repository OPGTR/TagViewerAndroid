package dev.wander.android.opentagviewer.ui.maps;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;

import com.google.android.material.color.MaterialColors;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import dev.wander.android.opentagviewer.R;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The map's round markers: a small dark disc per tag, and a larger filled one with a white ring
 * for the tag whose card is showing. Centred on the position (anchor 0.5), unlike the history
 * screen's pins, whose point is at the position.
 *
 * <p>Colours come from the context's theme, so wallpaper colours reach them, and the cache is
 * keyed on every colour used.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RoundMarkers {
    private static final int SMALL_DP = 38;
    private static final int SELECTED_DP = 52;
    private static final int DOT_DP = 22;
    @ColorInt private static final int MY_POSITION = 0xFF6FA8EC;

    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    /**
     * @param emoji the tag's emoji, or null to draw {@code icon}
     * @param tint  whether {@code icon} is one flat shape to colour, or carries its own colours
     */
    public static synchronized Bitmap forTag(final Context context, @Nullable final String emoji,
                                             @DrawableRes final int icon, final boolean tint,
                                             final boolean selected) {
        final int accent = MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorPrimary, 0xFFF2AA63);
        final int fill = selected
                ? MaterialColors.getColor(context, com.google.android.material.R.attr.colorTertiary, 0xFFFF8F80)
                : ContextCompat.getColor(context, R.color.glass_solid_mid);
        final int onFill = selected
                ? MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnTertiary, 0xFF3B0A05)
                : accent;
        final String key = String.format(Locale.ROOT, "%s|%d|%b|%b|%x|%x", emoji, icon, tint, selected, fill, onFill);
        final Bitmap cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        final Resources resources = context.getResources();
        final float dp = resources.getDisplayMetrics().density;
        final int size = Math.round((selected ? SELECTED_DP : SMALL_DP) * dp);
        final Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        final float middle = size / 2f;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float radius = middle - 2 * dp;

        // A soft edge, so the disc lifts off a map of any colour
        paint.setColor(0x33000000);
        canvas.drawCircle(middle, middle + dp * .6f, radius + 1.2f * dp, paint);

        if (selected) {
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(middle, middle, radius, paint);
            paint.setColor(fill);
            canvas.drawCircle(middle, middle, radius - 2.6f * dp, paint);
        } else {
            // Opaque first: a paint's own alpha, here the shadow's, fades its shader as well
            paint.setColor(0xFFFFFFFF);
            paint.setShader(new LinearGradient(0, 0, size, size,
                    ContextCompat.getColor(context, R.color.glass_solid_top),
                    ContextCompat.getColor(context, R.color.glass_solid_bottom), Shader.TileMode.CLAMP));
            canvas.drawCircle(middle, middle, radius, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp);
            paint.setColor(ColorUtils.setAlphaComponent(accent, 0x8C));
            canvas.drawCircle(middle, middle, radius - dp / 2, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        if (emoji != null) {
            final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize((selected ? 22 : 17) * dp);
            final Paint.FontMetrics metrics = text.getFontMetrics();
            canvas.drawText(emoji, middle, middle - (metrics.ascent + metrics.descent) / 2f, text);
        } else {
            final Drawable drawable = DrawableCompat.wrap(Objects.requireNonNull(
                    ContextCompat.getDrawable(context, icon)).mutate());
            if (tint) {
                DrawableCompat.setTint(drawable, onFill);
            }
            final int half = Math.round((selected ? 11 : 9) * dp);
            final int m = Math.round(middle);
            drawable.setBounds(m - half, m - half, m + half, m + half);
            drawable.draw(canvas);
        }

        CACHE.put(key, bitmap);
        return bitmap;
    }

    /** The phone's own position: a blue dot in a white ring. */
    public static Bitmap myLocation(final Resources resources) {
        final float dp = resources.getDisplayMetrics().density;
        final int size = Math.round(DOT_DP * dp);
        final Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        final float middle = size / 2f;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0x33000000);
        canvas.drawCircle(middle, middle, middle - dp, paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(middle, middle, middle - 2 * dp, paint);
        paint.setColor(MY_POSITION);
        canvas.drawCircle(middle, middle, middle - 4.5f * dp, paint);
        return bitmap;
    }
}
