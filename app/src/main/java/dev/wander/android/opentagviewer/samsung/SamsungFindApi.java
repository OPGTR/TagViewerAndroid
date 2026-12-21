package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import java.io.IOException;

/**
 * What every SmartThings Find path shares: how a session ends, and how Samsung writes names and
 * battery levels. The calls themselves are in {@link SamsungAuth} and {@link SmartThingsFind}.
 */
public final class SamsungFindApi {

    private SamsungFindApi() {
    }

    /** The sign-in is over: only signing in again helps. */
    public static final class SessionExpiredException extends IOException {
        public SessionExpiredException(final String message) {
            super(message);
        }
    }

    /** Battery words SmartThings uses for a SmartTag, as percentages; -1 when unknown. */
    static int batteryPercent(@Nullable final String raw) {
        if (raw == null) {
            return -1;
        }
        switch (raw) {
            case "FULL": return 100;
            case "MEDIUM": return 50;
            case "LOW": return 15;
            case "VERY_LOW": return 5;
            default:
                try {
                    return Integer.parseInt(raw);
                } catch (final NumberFormatException e) {
                    return -1;
                }
        }
    }

    /**
     * Names arrive HTML-escaped, sometimes twice ("Benedev&amp;#39;s S22"). Only the entities that
     * occur in device names, rather than an HTML parser.
     */
    static String unescape(final String raw) {
        String s = raw;
        for (int pass = 0; pass < 3; pass++) {
            final String next = s.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&#x27;", "'");
            if (next.equals(s)) {
                break;
            }
            s = next;
        }
        return s;
    }
}
