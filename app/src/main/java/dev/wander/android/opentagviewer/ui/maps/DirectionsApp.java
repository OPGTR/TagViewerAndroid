package dev.wander.android.opentagviewer.ui.maps;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.util.Locale;

import dev.wander.android.opentagviewer.R;

/**
 * Which application "Directions" opens: Google Maps, Waze, or whatever the phone uses for a
 * {@code geo:} link.
 *
 * <p><b>Until the person picks one, it is Google Maps only where Google Maps is installed</b>, and
 * the phone's own choice otherwise. Naming a package that is not there made the button do nothing
 * (see {@code MapsActivity#onClickNavigateTo}), so a named one is always checked first, and both
 * are declared in the manifest's {@code <queries>} for that check to see them.
 */
public enum DirectionsApp {
    MAPS("com.google.android.apps.maps", R.id.open_with_maps),
    WAZE("com.waze", R.id.open_with_waze),
    OTHER(null, R.id.open_with_other);

    private static final String FILE = "map_look";
    private static final String KEY = "directions_app";

    private final String packageName;
    /** Its segment on the card. */
    public final int viewId;

    DirectionsApp(final String packageName, final int viewId) {
        this.packageName = packageName;
        this.viewId = viewId;
    }

    public boolean isInstalled(final Context context) {
        return this.packageName == null
                || context.getPackageManager().getLaunchIntentForPackage(this.packageName) != null;
    }

    public static DirectionsApp chosen(final Context context) {
        final String stored = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null);
        for (final DirectionsApp app : values()) {
            // One uninstalled since falls through to the default
            if (app.name().equals(stored) && app.isInstalled(context)) {
                return app;
            }
        }
        return MAPS.isInstalled(context) ? MAPS : OTHER;
    }

    public void choose(final Context context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, this.name()).apply();
    }

    public Intent directionsTo(final double latitude, final double longitude) {
        final Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(this.address(latitude, longitude)));
        return this.packageName == null ? intent : intent.setPackage(this.packageName);
    }

    String address(final double latitude, final double longitude) {
        switch (this) {
            case MAPS:
                return String.format(Locale.ROOT,
                        "https://www.google.com/maps/dir/?api=1&destination=%.7f,%.7f", latitude, longitude);
            case WAZE:
                return String.format(Locale.ROOT,
                        "https://waze.com/ul?ll=%.7f,%.7f&navigate=yes", latitude, longitude);
            default:
                return String.format(Locale.ROOT, "geo:%.7f,%.7f?q=%.7f,%.7f",
                        latitude, longitude, latitude, longitude);
        }
    }
}
