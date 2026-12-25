package dev.wander.android.opentagviewer.homeassistant;

import static dev.wander.android.opentagviewer.AppKeyStoreConstants.KEYSTORE_ALIAS_HOME_ASSISTANT;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;

/**
 * The Home Assistant link: its address, the refresh token, and what each tag was registered as.
 *
 * <p>The refresh token is encrypted with a keystore key, like the Apple session: it can register
 * devices on the person's Home Assistant. Registrations are not secret - a webhook id only lets
 * somebody move that one tracker - but they are kept here so a tag is registered once, not once
 * per report, which would fill Home Assistant with copies.
 *
 * <p>SharedPreferences, committed synchronously: the publisher runs on a worker thread, and a
 * registration written with {@code apply()} and lost to a process death would register the tag a
 * second time on the next report.
 */
public final class HomeAssistantSettings {
    private static final String TAG = HomeAssistantSettings.class.getSimpleName();

    private static final String URL = "url";
    private static final String REFRESH_ENCRYPTED = "refresh_token_encrypted";
    private static final String ENABLED = "enabled";
    private static final String LAST_ERROR = "last_error";
    private static final String LAST_SENT_AT = "last_sent_at";
    private static final String REGISTRATION = "registration_";
    private static final String SENT_TIMESTAMP = "sent_ts_";
    private static final String SENT_AT = "sent_at_";
    private static final String SENT_LAT = "sent_lat_";
    private static final String SENT_LON = "sent_lon_";
    private static final String SENSOR = "sensor_";
    private static final String SENT_BATTERY = "sent_battery_";
    private static final String BACKGROUND_AT = "background_at";
    private static final String BACKGROUND_APPLE_FAILED = "background_apple_failed";

    private final SharedPreferences prefs;
    private final AppCryptographyUtil crypto = new AppCryptographyUtil();

    public HomeAssistantSettings(final Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences("home_assistant", Context.MODE_PRIVATE);
    }

    public String url() {
        return this.prefs.getString(URL, "");
    }

    public boolean isLinked() {
        return !this.url().isEmpty() && this.refreshToken() != null;
    }

    public boolean isEnabled() {
        return this.isLinked() && this.prefs.getBoolean(ENABLED, true);
    }

    public void setEnabled(final boolean enabled) {
        this.prefs.edit().putBoolean(ENABLED, enabled).commit();
    }

    @Nullable
    public String refreshToken() {
        final String stored = this.prefs.getString(REFRESH_ENCRYPTED, null);
        if (stored == null) {
            return null;
        }
        try {
            final byte[] plain = this.crypto.decrypt(AppCryptographyUtil.AppEncryptedData.fromFlattened(
                    Base64.decode(stored, Base64.NO_WRAP)), KEYSTORE_ALIAS_HOME_ASSISTANT);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (final RuntimeException e) {
            Log.w(TAG, "Could not decrypt the Home Assistant token; signing in again is needed", e);
            return null;
        }
    }

    /** A new link: forgets every registration, since they belonged to the previous instance. */
    public void link(final String url, final String refreshToken) {
        final byte[] flattened = this.crypto.encrypt(refreshToken.getBytes(StandardCharsets.UTF_8),
                KEYSTORE_ALIAS_HOME_ASSISTANT).flatten();
        this.forgetEverything();
        this.prefs.edit()
                .putString(URL, url)
                .putString(REFRESH_ENCRYPTED, Base64.encodeToString(flattened, Base64.NO_WRAP))
                .putBoolean(ENABLED, true)
                .commit();
    }

    public void unlink() {
        this.forgetEverything();
    }

    private void forgetEverything() {
        this.prefs.edit().clear().commit();
    }

    @Nullable
    public HomeAssistantClient.Registration registration(final String beaconId) {
        return HomeAssistantClient.Registration.fromJson(this.prefs.getString(REGISTRATION + beaconId, null));
    }

    public void storeRegistration(final String beaconId, final HomeAssistantClient.Registration registration) {
        this.prefs.edit().putString(REGISTRATION + beaconId, registration.toJson()).commit();
    }

    public int registeredCount() {
        int n = 0;
        for (final String key : this.prefs.getAll().keySet()) {
            if (key.startsWith(REGISTRATION)) {
                n++;
            }
        }
        return n;
    }

    public boolean sensorRegistered(final String beaconId) {
        return this.prefs.getBoolean(SENSOR + beaconId, false);
    }

    /** What was last sent for a tag, for {@link HomeAssistantPublisher#shouldSend}. */
    public HomeAssistantPublisher.LastSent lastSent(final String beaconId) {
        return new HomeAssistantPublisher.LastSent(
                this.prefs.getLong(SENT_TIMESTAMP + beaconId, 0L),
                this.prefs.getLong(SENT_AT + beaconId, 0L),
                Double.longBitsToDouble(this.prefs.getLong(SENT_LAT + beaconId, 0L)),
                Double.longBitsToDouble(this.prefs.getLong(SENT_LON + beaconId, 0L)));
    }

    public void recordSent(final String beaconId, final long reportTimestampMs, final long nowMs,
                           final double latitude, final double longitude) {
        this.prefs.edit()
                .putLong(SENT_TIMESTAMP + beaconId, reportTimestampMs)
                .putLong(SENT_AT + beaconId, nowMs)
                .putLong(SENT_LAT + beaconId, Double.doubleToRawLongBits(latitude))
                .putLong(SENT_LON + beaconId, Double.doubleToRawLongBits(longitude))
                .putBoolean(SENSOR + beaconId, true)
                .putLong(LAST_SENT_AT, nowMs)
                .remove(LAST_ERROR)
                .commit();
    }

    /** The battery last sent for a tag, as {@link HomeAssistantPublisher#batteryKey} wrote it. */
    @Nullable
    public String sentBattery(final String beaconId) {
        return this.prefs.getString(SENT_BATTERY + beaconId, null);
    }

    public void recordBatterySent(final String beaconId, final String battery, final long nowMs) {
        this.prefs.edit().putString(SENT_BATTERY + beaconId, battery)
                .putLong(LAST_SENT_AT, nowMs).remove(LAST_ERROR).commit();
    }

    /** When the app last updated by itself while closed, or 0. */
    public long backgroundAt() {
        return this.prefs.getLong(BACKGROUND_AT, 0L);
    }

    /** Whether that update could not ask Apple. */
    public boolean backgroundAppleFailed() {
        return this.prefs.getBoolean(BACKGROUND_APPLE_FAILED, false);
    }

    public void recordBackground(final long nowMs, final boolean appleFailed) {
        this.prefs.edit().putLong(BACKGROUND_AT, nowMs)
                .putBoolean(BACKGROUND_APPLE_FAILED, appleFailed).commit();
    }

    public long lastSentAt() {
        return this.prefs.getLong(LAST_SENT_AT, 0L);
    }

    @Nullable
    public String lastError() {
        return this.prefs.getString(LAST_ERROR, null);
    }

    public void recordError(final String message) {
        this.prefs.edit().putString(LAST_ERROR, message).commit();
    }
}
