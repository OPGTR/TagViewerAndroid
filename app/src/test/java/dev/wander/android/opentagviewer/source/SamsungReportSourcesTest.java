package dev.wander.android.opentagviewer.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;
import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.FetchResult;
import io.reactivex.rxjava3.core.Observable;

/**
 * Samsung devices take their reports from SmartThings Find and never from Apple: FindMy.py
 * raises on an accessory type it does not know, so handing it one would fail the whole fetch.
 */
public class SamsungReportSourcesTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final String TAG = ExternalAccessory.newSamsung("dev1", "usr1", "Keys", "TAG");
    private static final String PHONE = ExternalAccessory.newSamsung("dev2", "usr1", "Galaxy S25", "PHONE");

    private static final class FakeSamsung implements ReportSources.Samsung {
        final List<BeaconLocationReport> reports = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        boolean failing;

        final List<String> batteriesAsked = new ArrayList<>();

        @Override
        public List<BeaconLocationReport> reports(final String beaconId, final String deviceId,
                                                  final String userId, final boolean askNow,
                                                  final boolean wait) throws Exception {
            this.asked.add(deviceId + ":" + userId + ":" + askNow + ":" + wait);
            if (this.failing) {
                throw new IOException("Samsung down");
            }
            return new ArrayList<>(this.reports);
        }

        @Override
        public void otherDevice(final String beaconId, final String deviceName) throws Exception {
            this.batteriesAsked.add(beaconId + ":" + deviceName);
            if (this.failing) {
                throw new IOException("Samsung down");
            }
        }
    }

    private final FakeSamsung samsung = new FakeSamsung();
    private final AtomicBoolean appleAsked = new AtomicBoolean(false);

    private ReportSources sources(final boolean configured) {
        return new ReportSources(() -> false, id -> null, new ReportSources.Google() {
            @Override
            public void locate(final String googleId, final int waitS) {
            }

            @Override
            public List<BeaconLocationReport> reports(final String googleId, final long sinceMs) {
                return new ArrayList<>();
            }
        }, () -> NOW, new HashMap<>(), () -> configured, this.samsung);
    }

    private Observable<FetchResult> apple() {
        return Observable.fromCallable(() -> {
            this.appleAsked.set(true);
            return new FetchResult(new HashMap<>(), new HashMap<>(), Set.of(), Set.of());
        });
    }

    private FetchResult fetch(final ReportSources sources, final String json, final boolean refresh) {
        return sources.fetch(new AccessoryRequest("samsung-x", json), NOW - 3_600_000L, NOW, refresh,
                this.apple()).blockingFirst();
    }

    private static BeaconLocationReport at(final long timestamp) {
        return BeaconLocationReport.builder().timestamp(timestamp).publishedAt(timestamp)
                .latitude(48.85).longitude(2.35).provenance(LocationReport.PROVENANCE_SAMSUNG).build();
    }

    @Test
    public void aSamsungDeviceNeverReachesApple() {
        this.samsung.reports.add(at(NOW - 1000));
        final FetchResult result = this.fetch(this.sources(true), TAG, false);
        assertFalse("Apple was asked about a Samsung device", this.appleAsked.get());
        assertEquals(1, result.getReports().get("samsung-x").size());
    }

    @Test
    public void notSignedInMeansNoReportsAndNoApple() {
        final FetchResult result = this.fetch(this.sources(false), TAG, true);
        assertFalse(this.appleAsked.get());
        assertTrue(this.samsung.asked.isEmpty());
        assertTrue(result.getReports().get("samsung-x").isEmpty());
    }

    /** A SmartTag only has a location when a Galaxy passes it, so every fetch asks; no wait. */
    @Test
    public void aSmartTagIsAlwaysAskedButOnlyARefreshWaits() {
        this.fetch(this.sources(true), TAG, false);
        this.fetch(this.sources(true), TAG, true);
        assertEquals(List.of("dev1:usr1:true:false", "dev1:usr1:true:true"), this.samsung.asked);
    }

    /**
     * The tracker API has no location for a phone, so it is never asked for one - only for its
     * battery, which comes from SmartThings' device list by name.
     */
    @Test
    public void aPhoneIsNeverAskedForALocationOnlyItsBattery() {
        this.fetch(this.sources(true), PHONE, false);
        final FetchResult result = this.fetch(this.sources(true), PHONE, true);
        assertTrue(this.samsung.asked.isEmpty());
        assertEquals(List.of("samsung-x:Galaxy S25", "samsung-x:Galaxy S25"), this.samsung.batteriesAsked);
        assertFalse(this.appleAsked.get());
        assertTrue(result.getReports().get("samsung-x").isEmpty());
    }

    @Test
    public void aFailingBatteryLookupIsNotAnError() {
        this.samsung.failing = true;
        assertTrue(this.fetch(this.sources(true), PHONE, false).getReports().get("samsung-x").isEmpty());
    }

    @Test
    public void aFailingSamsungGivesNoReportsRatherThanAnError() {
        this.samsung.failing = true;
        final FetchResult result = this.fetch(this.sources(true), TAG, true);
        assertTrue(result.getReports().get("samsung-x").isEmpty());
    }

    @Test
    public void reportsNewerThanTheWindowAreDropped() {
        this.samsung.reports.add(at(NOW + 60_000));
        assertTrue(this.fetch(this.sources(true), TAG, false).getReports().get("samsung-x").isEmpty());
    }

    @Test
    public void theTypeIsRecognisedAndHasNoAppleKeys() {
        assertTrue(ExternalAccessory.isSamsung(TAG));
        assertTrue(ExternalAccessory.hasNoAppleKeys(TAG));
        assertTrue(ExternalAccessory.isSamsungTag(TAG));
        assertFalse(ExternalAccessory.isSamsungTag(PHONE));
        // Phones, watches and earbuds are listed under Devices, SmartTags under Items
        assertTrue(ExternalAccessory.isSamsungDevice(PHONE));
        assertFalse(ExternalAccessory.isSamsungDevice(TAG));
        assertFalse(ExternalAccessory.isSamsungDevice(ExternalAccessory.newGoogle("g", "G")));
        assertFalse(ExternalAccessory.isGoogle(TAG));
        assertEquals("dev1", ExternalAccessory.samsungDeviceId(TAG));
        assertEquals("usr1", ExternalAccessory.samsungUserId(TAG));
        assertTrue(ExternalAccessory.hasNoAppleKeys(ExternalAccessory.newGoogle("g", "G")));
        assertFalse(ExternalAccessory.hasNoAppleKeys(
                "{\"type\":\"custom_rolling_key_accessory\",\"identifier\":\"tag\"}"));
    }
}
