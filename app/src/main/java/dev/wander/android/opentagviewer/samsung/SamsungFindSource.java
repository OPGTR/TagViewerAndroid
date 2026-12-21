package dev.wander.android.opentagviewer.samsung;

import android.util.Log;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;
import dev.wander.android.opentagviewer.source.ReportSources;

/**
 * SmartThings Find as a report source: the device's last known location, as one report.
 *
 * <p>SmartThings Find keeps a location per device, not a history, so each fetch brings at most
 * one report; the database drops it if it already holds it, and the history builds up from what
 * the app happened to fetch.
 *
 * <p>An expired session is remembered in the settings, so the SmartThings Find screen can say
 * "sign in again" rather than the map going quiet with no explanation.
 */
public final class SamsungFindSource implements ReportSources.Samsung {
    private static final String TAG = SamsungFindSource.class.getSimpleName();

    /** How long a refresh waits for a device to answer a fresh location request. */
    static final long WAIT_FOR_ANSWER_MS = 8_000L;

    /** One client per session, so the CSRF token is reused rather than fetched per device. */
    private static SamsungFindApi shared;
    private static String sharedSession;

    private final ExtraSourcesSettings settings;

    public SamsungFindSource(final ExtraSourcesSettings settings) {
        this.settings = settings;
    }

    public static synchronized SamsungFindApi api(final String session) {
        if (shared == null || !session.equals(sharedSession)) {
            shared = new SamsungFindApi(session);
            sharedSession = session;
        }
        return shared;
    }

    @Override
    public List<BeaconLocationReport> reports(final String deviceId, final String userId,
                                              final boolean askNow, final boolean waitForAnswer)
            throws Exception {
        final String session = this.settings.get(ExtraSourcesSettings.SAMSUNG_SESSION);
        if (session.isEmpty()) {
            return new ArrayList<>();
        }
        final SamsungFindApi api = api(session);
        try {
            if (askNow) {
                try {
                    api.requestLocation(deviceId, userId);
                    if (waitForAnswer) {
                        Thread.sleep(WAIT_FOR_ANSWER_MS);
                    }
                } catch (final SamsungFindApi.SessionExpiredException e) {
                    throw e;
                } catch (final Exception e) {
                    // The stored location is still worth showing
                    Log.w(TAG, "Samsung location request failed for " + deviceId, e);
                }
            }
            final SamsungFindApi.Location location = api.lastLocation(deviceId);
            SamsungSession.markWorking(this.settings);
            final List<BeaconLocationReport> reports = new ArrayList<>();
            final BeaconLocationReport report = toReport(location);
            if (report != null) {
                reports.add(report);
            }
            return reports;
        } catch (final SamsungFindApi.SessionExpiredException e) {
            SamsungSession.markExpired(this.settings);
            throw e;
        }
    }

    @Nullable
    static BeaconLocationReport toReport(@Nullable final SamsungFindApi.Location location) {
        if (location == null) {
            return null;
        }
        return BeaconLocationReport.builder()
                .publishedAt(location.timestampMs)
                .description("Samsung SmartThings Find")
                .timestamp(location.timestampMs)
                .confidence(0)
                .latitude(location.latitude)
                .longitude(location.longitude)
                .horizontalAccuracy(location.accuracyM)
                .status(0)
                .provenance(LocationReport.PROVENANCE_SAMSUNG)
                .build();
    }
}
