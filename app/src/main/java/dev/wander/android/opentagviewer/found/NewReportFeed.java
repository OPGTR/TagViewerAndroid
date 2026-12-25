package dev.wander.android.opentagviewer.found;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.subjects.PublishSubject;
import io.reactivex.rxjava3.subjects.Subject;

/**
 * Every location report the app writes, as it is written, in one stream.
 *
 * <p><b>Why a feed rather than a call at each place reports arrive.</b> They arrive in three: a
 * fetch from the map ({@code BeaconRepository.storeFetchResult}), a fetch from the history screen
 * (the same method), and a Bluetooth sighting written by {@code NearbyScanService} or a screen
 * ({@code BeaconRepository.recordLocalSighting}). "Notify when found" has to hear all of them,
 * and a fourth source added later has to be heard too without anybody remembering this feature
 * exists. So the repository publishes here, at the two methods every report goes through, and
 * {@link FoundNotifier} is the one subscriber.
 *
 * <p>Process-wide, because the background service and the screens share a process and the
 * repository is constructed more than once. Hot and unbuffered: a report written while nothing
 * is subscribed is not replayed, which is fine because the subscriber lives for the whole
 * process, started from {@code OpenAirTagApplication}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class NewReportFeed {

    /** One written report, reduced to what a listener needs. */
    public static final class Report {
        public final String beaconId;
        public final long timestampMs;
        public final double latitude;
        public final double longitude;
        public final boolean local;
        /** Horizontal accuracy in metres, 0 when unknown. */
        public final long accuracyM;

        public Report(final String beaconId, final long timestampMs,
                      final double latitude, final double longitude, final boolean local) {
            this(beaconId, timestampMs, latitude, longitude, local, 0L);
        }

        public Report(final String beaconId, final long timestampMs,
                      final double latitude, final double longitude, final boolean local,
                      final long accuracyM) {
            this.beaconId = beaconId;
            this.timestampMs = timestampMs;
            this.latitude = latitude;
            this.longitude = longitude;
            this.local = local;
            this.accuracyM = accuracyM;
        }
    }

    private static final Subject<Report> FEED = PublishSubject.<Report>create().toSerialized();

    /** Called by the repository after a successful write. Never throws. */
    public static void publish(final Report report) {
        try {
            FEED.onNext(report);
        } catch (RuntimeException e) {
            // A broken listener must never turn a successful write into a failed one.
        }
    }

    public static Observable<Report> reports() {
        return FEED.hide();
    }
}
