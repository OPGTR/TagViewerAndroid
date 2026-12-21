package dev.wander.android.opentagviewer.samsung;

import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;

/**
 * Whether the stored SmartThings Find session last worked. Kept beside the session itself, in
 * the extra sources' settings, so signing out clears both.
 */
public final class SamsungSession {
    static final String STATE = "samsung_state";
    static final String EXPIRED = "expired";

    private SamsungSession() {
    }

    public static void markExpired(final ExtraSourcesSettings settings) {
        settings.put(STATE, EXPIRED);
    }

    public static void markWorking(final ExtraSourcesSettings settings) {
        if (EXPIRED.equals(settings.get(STATE))) {
            settings.put(STATE, "");
        }
    }

    public static boolean isExpired(final ExtraSourcesSettings settings) {
        return EXPIRED.equals(settings.get(STATE));
    }

    public static void store(final ExtraSourcesSettings settings, final String session) {
        settings.put(ExtraSourcesSettings.SAMSUNG_SESSION, session);
        settings.put(STATE, "");
    }

    public static void signOut(final ExtraSourcesSettings settings) {
        settings.put(ExtraSourcesSettings.SAMSUNG_SESSION, "");
        settings.put(STATE, "");
    }
}
