package dev.wander.android.opentagviewer.homeassistant;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import dev.wander.android.opentagviewer.BuildConfig;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.battery.BatteryReading;
import dev.wander.android.opentagviewer.battery.KnownBattery;
import dev.wander.android.opentagviewer.ble.FindMyAdvertisement;
import dev.wander.android.opentagviewer.ble.NearbyTagLabel;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.found.NewReportFeed;
import dev.wander.android.opentagviewer.source.ExternalAccessory;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import io.reactivex.rxjava3.core.Scheduler;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Sends each tag's newest location to Home Assistant as it is written.
 *
 * <p>Listens to {@link NewReportFeed}, like "Notify when found" (AGENTS.md rule 25), so a fetch
 * from Apple, Google or Samsung and a Bluetooth sighting all reach Home Assistant without any of
 * them knowing it exists. On one thread of its own, so reports are sent in order and a tag is
 * never registered twice by two reports racing.
 *
 * <p><b>It only sends; it fetches nothing.</b> Home Assistant hears what the app hears: while the
 * map is open, from the background Bluetooth listening, and, with the app closed, from
 * {@code BackgroundRefreshJob}, which fetches every quarter of an hour and then calls
 * {@link #publishPending} for whatever an earlier attempt could not deliver.
 *
 * <p>The battery goes along whenever it has changed, from {@link KnownBattery}.
 */
public final class HomeAssistantPublisher {
    private static final String TAG = HomeAssistantPublisher.class.getSimpleName();

    /** Below this, a new report for a tag that has not moved is not worth a request. */
    static final long MIN_INTERVAL_MS = 60_000L;
    /** A move this far is always sent, however recent the last one. */
    static final double ALWAYS_SEND_METRES = 50.0;

    private static final Scheduler ONE_AT_A_TIME = Schedulers.from(Executors.newSingleThreadExecutor());
    private static Disposable running;
    private static final Object SENDING = new Object();

    /** What was last sent for a tag. */
    public static final class LastSent {
        final long reportTimestampMs;
        final long sentAtMs;
        final double latitude;
        final double longitude;

        public LastSent(final long reportTimestampMs, final long sentAtMs, final double latitude,
                        final double longitude) {
            this.reportTimestampMs = reportTimestampMs;
            this.sentAtMs = sentAtMs;
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    private final Context context;
    private final HomeAssistantSettings settings;
    private final KnownBattery battery;
    @Nullable private HomeAssistantClient.Tokens tokens;

    public HomeAssistantPublisher(final Context context) {
        this.context = context.getApplicationContext();
        this.settings = new HomeAssistantSettings(this.context);
        this.battery = new KnownBattery(this.context);
    }

    /** Starts listening for the life of the process. Idempotent. */
    public static synchronized void start(final Context context) {
        if (running != null && !running.isDisposed()) {
            return;
        }
        final HomeAssistantPublisher publisher = new HomeAssistantPublisher(context);
        running = NewReportFeed.reports()
                .observeOn(ONE_AT_A_TIME)
                .subscribe(report -> publisher.publish(report, false),
                        error -> Log.e(TAG, "The Home Assistant publisher stopped", error));
    }

    /**
     * Whether a report is worth sending: newer than the last one sent, and either a real move or
     * the first in a while. Sending every Bluetooth sighting of a tag sitting on a desk would be a
     * request a minute for nothing.
     */
    static boolean shouldSend(final LastSent last, final long reportTimestampMs,
                              final double latitude, final double longitude, final long nowMs) {
        if (reportTimestampMs <= last.reportTimestampMs) {
            return false;
        }
        if (last.sentAtMs == 0L) {
            return true;
        }
        return nowMs - last.sentAtMs >= MIN_INTERVAL_MS
                || metresBetween(last.latitude, last.longitude, latitude, longitude) >= ALWAYS_SEND_METRES;
    }

    static double metresBetween(final double lat1, final double lon1, final double lat2, final double lon2) {
        final double r = 6_371_000.0;
        final double dLat = Math.toRadians(lat2 - lat1);
        final double dLon = Math.toRadians(lon2 - lon1);
        final double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** A stable id per tag, without putting the tag's own id (sometimes a serial) in Home Assistant. */
    static String deviceIdFor(final String beaconId) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("opentagviewer:" + beaconId).getBytes(StandardCharsets.UTF_8));
            final StringBuilder sb = new StringBuilder("opentagviewer_");
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Maker and model as Home Assistant's device page should show them. */
    static String[] makerAndModel(@Nullable final String accessoryJson, final boolean airTag) {
        if (ExternalAccessory.isSamsung(accessoryJson)) {
            return new String[] {"Samsung", "SmartThings Find"};
        }
        if (ExternalAccessory.isGoogle(accessoryJson)) {
            return new String[] {"Google", "Find Hub"};
        }
        if (ExternalAccessory.isOpenHaystack(accessoryJson)) {
            return new String[] {"OpenHaystack", "Find My tag"};
        }
        return new String[] {"Apple", airTag ? "AirTag" : "Find My"};
    }

    /** Sends every tag's newest known location now. Blocking. Returns how many went. */
    public int publishAllNow() throws IOException {
        return this.publishStored(true);
    }

    /**
     * Sends what Home Assistant does not have yet: a location that could not be delivered when it
     * arrived, and a battery that changed without the tag moving. Blocking.
     */
    public int publishPending() throws IOException {
        return this.publishStored(false);
    }

    private int publishStored(final boolean force) throws IOException {
        final BeaconRepository repo = new BeaconRepository(OpenTagViewerDatabase.getInstance(this.context));
        final Map<String, BeaconLocationReport> latest = repo.getLastLocationsForAll().blockingFirst();
        int sent = 0;
        IOException failure = null;
        for (final Map.Entry<String, BeaconLocationReport> e : latest.entrySet()) {
            final BeaconLocationReport r = e.getValue();
            if (r == null) {
                continue;
            }
            try {
                if (this.send(e.getKey(), r.getTimestamp(), r.getLatitude(), r.getLongitude(),
                        r.getHorizontalAccuracy(), force)) {
                    sent++;
                }
            } catch (final IOException ex) {
                failure = ex;
                if (!(ex instanceof HomeAssistantClient.HaException)) {
                    // Nothing answered at all, so the next tag would only wait out the same
                    // timeout - minutes of it, with several tags, away from home.
                    break;
                }
            }
        }
        if (sent == 0 && failure != null) {
            throw failure;
        }
        return sent;
    }

    private void publish(final NewReportFeed.Report report, final boolean force) {
        try {
            this.send(report.beaconId, report.timestampMs, report.latitude, report.longitude,
                    report.accuracyM, force);
        } catch (final IOException e) {
            Log.w(TAG, "Could not send " + report.beaconId + " to Home Assistant", e);
        }
    }

    /** What a battery reading comes down to for Home Assistant: a change in this is worth sending. */
    static String batteryKey(final BatteryReading reading) {
        return reading.level.name() + "|" + (reading.percent == null ? "" : reading.percent);
    }

    /** Whether the battery last sent carried a percentage. */
    static boolean hadPercent(@Nullable final String sentKey) {
        return sentKey != null && !sentKey.endsWith("|");
    }

    static boolean isLow(final FindMyAdvertisement.BatteryLevel level) {
        return level == FindMyAdvertisement.BatteryLevel.LOW
                || level == FindMyAdvertisement.BatteryLevel.VERY_LOW;
    }

    /**
     * Sends a tag's location, its battery, or both, whichever Home Assistant does not have.
     *
     * <p><b>One lock for the whole process, not one per publisher.</b> The feed's publisher, the
     * "send now" button and the background job each have their own, and two of them sending a new
     * tag at once would register it twice.
     */
    private boolean send(final String beaconId, final long timestampMs,
                         final double latitude, final double longitude,
                         final long accuracyM, final boolean force) throws IOException {
        synchronized (SENDING) {
            return this.sendHoldingTheLock(beaconId, timestampMs, latitude, longitude, accuracyM, force);
        }
    }

    private boolean sendHoldingTheLock(final String beaconId, final long timestampMs,
                                       final double latitude, final double longitude,
                                       final long accuracyM, final boolean force) throws IOException {
        if (!this.settings.isEnabled()) {
            return false;
        }
        final long now = System.currentTimeMillis();
        final boolean locationDue = force
                || shouldSend(this.settings.lastSent(beaconId), timestampMs, latitude, longitude, now);
        final BatteryReading battery = this.battery.get(beaconId);
        final String sentBattery = this.settings.sentBattery(beaconId);
        final boolean batteryDue = battery != null
                && (force || !batteryKey(battery).equals(sentBattery));
        if (!locationDue && !batteryDue) {
            return false;
        }
        final HomeAssistantClient client = new HomeAssistantClient(this.settings.url());
        try {
            HomeAssistantClient.Registration registration = this.settings.registration(beaconId);
            if (registration == null) {
                final HomeAssistantClient.Device device = this.describe(beaconId);
                if (device == null) {
                    return false;
                }
                registration = client.register(this.accessToken(client, now), device, BuildConfig.VERSION_NAME);
                this.settings.storeRegistration(beaconId, registration);
            }
            if (locationDue) {
                client.sendLocation(registration, latitude, longitude, accuracyM, timestampMs,
                        this.context.getString(R.string.home_assistant_last_seen_sensor),
                        this.settings.sensorRegistered(beaconId));
                this.settings.recordSent(beaconId, timestampMs, now, latitude, longitude);
            }
            if (batteryDue) {
                client.sendBattery(registration, battery.percent,
                        this.context.getString(NearbyTagLabel.shortBatteryLabel(battery.level)),
                        isLow(battery.level), hadPercent(sentBattery),
                        sentBattery != null && !hadPercent(sentBattery),
                        new HomeAssistantClient.BatteryNames(
                                this.context.getString(R.string.home_assistant_battery_sensor),
                                this.context.getString(R.string.home_assistant_battery_level_sensor),
                                this.context.getString(R.string.home_assistant_battery_low_sensor)));
                this.settings.recordBatterySent(beaconId, batteryKey(battery), now);
            }
            return true;
        } catch (final IOException e) {
            this.settings.recordError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            throw e;
        }
    }

    private String accessToken(final HomeAssistantClient client, final long now) throws IOException {
        if (this.tokens != null && now < this.tokens.expiresAtMs) {
            return this.tokens.accessToken;
        }
        final String refresh = this.settings.refreshToken();
        if (refresh == null) {
            throw new HomeAssistantClient.HaException("Not signed in to Home Assistant", 401);
        }
        this.tokens = client.refresh(refresh, now);
        return this.tokens.accessToken;
    }

    @Nullable
    private HomeAssistantClient.Device describe(final String beaconId) {
        try {
            final var data = new BeaconRepository(OpenTagViewerDatabase.getInstance(this.context))
                    .getById(beaconId).blockingFirst();
            final List<BeaconInformation> parsed = BeaconDataParser.parse(List.of(data));
            if (parsed.isEmpty()) {
                return null;
            }
            final BeaconInformation info = parsed.get(0);
            final String name = info.getName() == null || info.getName().isEmpty() ? beaconId : info.getName();
            final String[] mm = makerAndModel(info.getOwnedBeaconAccessoryJson(), info.isAirTag());
            return new HomeAssistantClient.Device(deviceIdFor(beaconId), name, mm[0], mm[1]);
        } catch (final RuntimeException e) {
            Log.w(TAG, "Could not describe " + beaconId + " for Home Assistant", e);
            return null;
        }
    }
}
