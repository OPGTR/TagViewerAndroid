package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.wander.android.opentagviewer.battery.BatteryReading;
import dev.wander.android.opentagviewer.battery.KnownBattery;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;
import dev.wander.android.opentagviewer.source.ReportSources;

/**
 * SmartThings Find as a report source: a SmartTag's last known location, as one report.
 *
 * <p>SmartThings Find keeps a location per device, not a history, so each fetch brings at most
 * one report; the database drops it if it already holds it, and the history builds up from what
 * the app happened to fetch. A SmartTag's location is refreshed by Samsung whenever a Galaxy
 * phone passes it - the owner's own phone included - so there is nothing to ask for.
 *
 * <p>An ended sign-in is remembered, so the Samsung screen can say "sign in again" rather than the
 * map going quiet with no explanation.
 */
public final class SamsungFindSource implements ReportSources.Samsung {

    /**
     * How long SmartThings' device list, read for phone, watch and earbud batteries, is reused.
     * It is several pages, and a battery level does not need refreshing every fetch.
     */
    static final long BATTERY_LIST_FOR_MS = 20 * 60_000L;

    private static final Object BATTERY_LOCK = new Object();
    private static Map<String, Integer> batteryList;
    private static long batteryListAt;

    private final ExtraSourcesSettings settings;
    private final KnownBattery battery;

    public SamsungFindSource(final ExtraSourcesSettings settings, final KnownBattery battery) {
        this.settings = settings;
        this.battery = battery;
    }

    public static SmartThingsFind client(final ExtraSourcesSettings settings) {
        return new SmartThingsFind(new SamsungSession(settings), Locale.getDefault().toLanguageTag());
    }

    @Override
    public List<BeaconLocationReport> reports(final String beaconId, final String deviceId,
                                              final String userId, final boolean askNow,
                                              final boolean waitForAnswer) throws Exception {
        final SamsungSession session = new SamsungSession(this.settings);
        if (!session.isSignedIn()) {
            return new ArrayList<>();
        }
        try {
            final SmartThingsFind.Location location = client(this.settings).location(deviceId);
            session.markWorking();
            final List<BeaconLocationReport> reports = new ArrayList<>();
            final BeaconLocationReport report = toReport(location);
            if (report != null) {
                reports.add(report);
                this.battery.put(beaconId, BatteryReading.ofPercent(location.batteryPercent,
                        location.timestampMs, BatteryReading.Source.SAMSUNG));
            }
            session.lastProblem(report == null ? SamsungSession.NO_LOCATION : "");
            return reports;
        } catch (final SamsungFindApi.SessionExpiredException e) {
            session.markExpired();
            session.lastProblem("");
            throw e;
        } catch (final Exception e) {
            session.lastProblem(e.getMessage() == null || e.getMessage().isEmpty()
                    ? e.getClass().getSimpleName() : e.getMessage());
            throw e;
        }
    }

    @Override
    public void otherDevice(final String beaconId, @Nullable final String deviceName) throws Exception {
        final SamsungSession session = new SamsungSession(this.settings);
        if (deviceName == null || !session.isSignedIn() || session.isExpired()) {
            return;
        }
        final long now = System.currentTimeMillis();
        final Map<String, Integer> list;
        synchronized (BATTERY_LOCK) {
            if (batteryList == null || now - batteryListAt > BATTERY_LIST_FOR_MS) {
                batteryList = client(this.settings).batteriesByName();
                batteryListAt = now;
            }
            list = batteryList;
        }
        final Integer percent = list.get(SmartThingsFind.nameKey(deviceName));
        if (percent != null) {
            this.battery.put(beaconId, BatteryReading.ofPercent(percent, batteryListAt,
                    BatteryReading.Source.SAMSUNG));
        }
    }

    @Nullable
    static BeaconLocationReport toReport(@Nullable final SmartThingsFind.Location location) {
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
