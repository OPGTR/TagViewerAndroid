package dev.wander.android.opentagviewer.found;

import androidx.annotation.Nullable;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Whether a report means an item that was being watched for has been found.
 *
 * <p><b>Found means a report observed after the user asked.</b> Not written after: a fetch
 * routinely brings back reports from hours or days ago, and an item last seen yesterday was not
 * "found" by a fetch that happened to run after the switch was turned on - the user already knew
 * where it was yesterday. Apple's own "Notify When Found" has the same meaning: it fires on the
 * first new location.
 *
 * <p>Pure, tested on the JVM ({@code FoundDecisionTest}).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FoundDecision {

    /**
     * Reports stamped slightly before arming still count, by this much. The phone's clock and the
     * finder device's clock disagree by seconds in practice, and a tag heard in the same minute
     * the switch was turned on should not be missed for it.
     */
    static final long CLOCK_SLACK_MS = 60_000L;

    /**
     * @param armedAtMs when the user turned the switch on, or null if it is off.
     * @param reportTimestampMs when the report says the item was observed.
     * @return true if this report should notify.
     */
    public static boolean isFound(@Nullable final Long armedAtMs, final long reportTimestampMs) {
        if (armedAtMs == null) {
            return false;
        }
        return reportTimestampMs >= armedAtMs - CLOCK_SLACK_MS;
    }
}
