package dev.wander.android.opentagviewer.ui.maps;

import android.content.Context;

/** The map's own light or dark, when the person picked one apart from the app's theme. */
public final class MapLook {
    private static final String FILE = "map_look";
    private static final String KEY = "map_style";

    private MapLook() {
    }

    /** {@code asTheApp} unless a style was picked for the map itself. */
    public static IMapProvider.MapStyle chosen(final Context context, final IMapProvider.MapStyle asTheApp) {
        final IMapProvider.MapStyle own = own(context);
        return own == IMapProvider.MapStyle.FOLLOW_SYSTEM ? asTheApp : own;
    }

    /** What was picked for the map; FOLLOW_SYSTEM stands for "as the app". */
    public static IMapProvider.MapStyle own(final Context context) {
        final String stored = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null);
        for (final IMapProvider.MapStyle style : IMapProvider.MapStyle.values()) {
            if (style.name().equals(stored)) {
                return style;
            }
        }
        return IMapProvider.MapStyle.FOLLOW_SYSTEM;
    }

    public static void choose(final Context context, final IMapProvider.MapStyle style) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, style.name()).apply();
    }
}
