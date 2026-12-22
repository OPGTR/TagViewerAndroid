package dev.wander.android.opentagviewer.ui.maps;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ble.FindMyAdvertisement;
import dev.wander.android.opentagviewer.ble.NearbyTagLabel;

/**
 * The card's battery pill: the icon, and the percentage where a source measured one or the level
 * in a word where none did. Turns to the warning colour when it is low.
 */
public final class BatteryPill {
    private BatteryPill() {
    }

    public static void show(final View card, @Nullable final FindMyAdvertisement.BatteryLevel level,
                            @Nullable final Integer percent) {
        final View pill = card.findViewById(R.id.device_battery_pill);
        final ImageView icon = card.findViewById(R.id.device_nearby_battery);
        final TextView text = card.findViewById(R.id.device_battery_text);
        NearbyBatteryIcon.show(icon, level);
        if (level == null) {
            pill.setVisibility(GONE);
            return;
        }
        final Context context = card.getContext();
        text.setText(percent != null ? context.getString(R.string.battery_percent, percent)
                : context.getString(NearbyTagLabel.shortBatteryLabel(level)));
        final boolean low = level == FindMyAdvertisement.BatteryLevel.LOW
                || level == FindMyAdvertisement.BatteryLevel.VERY_LOW;
        final int colour = low ? ContextCompat.getColor(context, R.color.alert)
                : MaterialColors.getColor(card, com.google.android.material.R.attr.colorOnSurfaceVariant);
        text.setTextColor(colour);
        icon.setImageTintList(ColorStateList.valueOf(colour));
        pill.setBackgroundResource(low ? R.drawable.battery_pill_low : R.drawable.battery_pill);
        pill.setVisibility(VISIBLE);
    }
}
