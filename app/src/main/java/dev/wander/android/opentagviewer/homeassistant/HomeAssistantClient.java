package dev.wander.android.opentagviewer.homeassistant;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Talks to a Home Assistant instance the way its own companion apps do, so that every tag turns
 * up there as an ordinary device with a {@code device_tracker} - on the map, in zones, in
 * automations - with nothing to install in Home Assistant.
 *
 * <ul>
 *   <li><b>Signing in</b> is Home Assistant's own OAuth page, in a WebView: the person types their
 *   Home Assistant password there, never into this app. The client id is a loopback URL and the
 *   redirect sits under it, which Home Assistant accepts without fetching anything (IndieAuth: same
 *   scheme and host). The WebView catches the redirect, so nothing listens on that port.</li>
 *   <li><b>Each tag is registered</b> through {@code /api/mobile_app/registrations}, as the
 *   companion app registers a phone. That creates a device and a tracker that survive a Home
 *   Assistant restart, unlike a state written through {@code /api/states}.</li>
 *   <li><b>Locations go to the registration's webhook</b>, which needs no token at all. So the
 *   refresh token is only used again to register a tag added later.</li>
 * </ul>
 *
 * <p>Blocking; call from a background thread. Pure Java over {@link HttpURLConnection}, so it is
 * tested on the JVM against a fake server - see {@code HomeAssistantClientTest}.
 */
public final class HomeAssistantClient {

    /** A loopback client id: Home Assistant accepts the redirect below because it shares its host. */
    public static final String CLIENT_ID = "http://127.0.0.1:47630/opentagviewer/";
    public static final String REDIRECT_URI = CLIENT_ID + "callback";

    static final String APP_ID = "dev.wander.android.opentagviewer";
    private static final int TIMEOUT_MS = 20_000;

    public static final class HaException extends IOException {
        public final int status;

        HaException(final String message, final int status) {
            super(message);
            this.status = status;
        }

        /** The sign-in was refused or revoked: only signing in again helps. */
        public boolean needsSignIn() {
            return this.status == 400 || this.status == 401 || this.status == 403;
        }
    }

    public static final class Tokens {
        public final String accessToken;
        @Nullable public final String refreshToken;
        public final long expiresAtMs;

        Tokens(final String accessToken, @Nullable final String refreshToken, final long expiresAtMs) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.expiresAtMs = expiresAtMs;
        }
    }

    /** What Home Assistant hands back for a registered tag. */
    public static final class Registration {
        public final String webhookId;
        @Nullable public final String cloudhookUrl;
        @Nullable public final String remoteUiUrl;

        public Registration(final String webhookId, @Nullable final String cloudhookUrl,
                            @Nullable final String remoteUiUrl) {
            this.webhookId = webhookId;
            this.cloudhookUrl = cloudhookUrl;
            this.remoteUiUrl = remoteUiUrl;
        }

        public String toJson() {
            try {
                return new JSONObject().put("webhook_id", this.webhookId)
                        .put("cloudhook_url", this.cloudhookUrl == null ? JSONObject.NULL : this.cloudhookUrl)
                        .put("remote_ui_url", this.remoteUiUrl == null ? JSONObject.NULL : this.remoteUiUrl)
                        .toString();
            } catch (final JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        @Nullable
        public static Registration fromJson(@Nullable final String json) {
            if (json == null || json.isEmpty()) {
                return null;
            }
            try {
                final JSONObject o = new JSONObject(json);
                final String id = o.optString("webhook_id", "");
                return id.isEmpty() ? null : new Registration(id, nonEmpty(o, "cloudhook_url"),
                        nonEmpty(o, "remote_ui_url"));
            } catch (final JSONException e) {
                return null;
            }
        }

        /**
         * Where to send, in order: Home Assistant Cloud's hook works from anywhere, the remote UI
         * next, and the address the person typed last - it is often only reachable at home.
         */
        public List<String> webhookUrls(final String baseUrl) {
            final List<String> urls = new ArrayList<>();
            if (this.cloudhookUrl != null) {
                urls.add(this.cloudhookUrl);
            }
            if (this.remoteUiUrl != null) {
                urls.add(join(this.remoteUiUrl, "/api/webhook/" + this.webhookId));
            }
            urls.add(join(baseUrl, "/api/webhook/" + this.webhookId));
            return urls;
        }
    }

    /** What the tracker should look like in Home Assistant's device list. */
    public static final class Device {
        public final String deviceId;
        public final String name;
        public final String manufacturer;
        public final String model;

        public Device(final String deviceId, final String name, final String manufacturer,
                      final String model) {
            this.deviceId = deviceId;
            this.name = name;
            this.manufacturer = manufacturer;
            this.model = model;
        }
    }

    private final String baseUrl;

    public HomeAssistantClient(final String baseUrl) {
        this.baseUrl = normaliseBaseUrl(baseUrl);
    }

    public String baseUrl() {
        return this.baseUrl;
    }

    /**
     * "homeassistant.local:8123" and "https://ha.example.com/" both mean something; this makes
     * them the base URL Home Assistant's paths are appended to.
     */
    public static String normaliseBaseUrl(final String typed) {
        String url = typed == null ? "" : typed.trim();
        if (url.isEmpty()) {
            return "";
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    /** The page the WebView opens to sign in. */
    public String authorizeUrl(final String state) {
        return this.baseUrl + "/auth/authorize?response_type=code"
                + "&client_id=" + encode(CLIENT_ID)
                + "&redirect_uri=" + encode(REDIRECT_URI)
                + "&state=" + encode(state);
    }

    /** The code in a redirect the WebView caught, or null if it is not our redirect. */
    @Nullable
    public static String codeFromRedirect(final String url, final String expectedState) {
        if (url == null || !url.startsWith(REDIRECT_URI)) {
            return null;
        }
        final String query;
        try {
            query = new URI(url).getRawQuery();
        } catch (final URISyntaxException e) {
            return null;
        }
        if (query == null || !expectedState.equals(queryParameter(query, "state"))) {
            return null;
        }
        return queryParameter(query, "code");
    }

    @Nullable
    private static String queryParameter(final String rawQuery, final String name) {
        for (final String pair : rawQuery.split("&")) {
            final int eq = pair.indexOf('=');
            final String key = eq < 0 ? pair : pair.substring(0, eq);
            if (key.equals(name)) {
                try {
                    return eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (final UnsupportedEncodingException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return null;
    }

    public Tokens exchangeCode(final String code, final long nowMs) throws IOException {
        return this.tokens("grant_type=authorization_code&code=" + encode(code)
                + "&client_id=" + encode(CLIENT_ID), null, nowMs);
    }

    public Tokens refresh(final String refreshToken, final long nowMs) throws IOException {
        return this.tokens("grant_type=refresh_token&refresh_token=" + encode(refreshToken)
                + "&client_id=" + encode(CLIENT_ID), refreshToken, nowMs);
    }

    private Tokens tokens(final String form, @Nullable final String keepRefresh, final long nowMs)
            throws IOException {
        final String body = request("POST", this.baseUrl + "/auth/token", form,
                "application/x-www-form-urlencoded", null);
        try {
            final JSONObject o = new JSONObject(body);
            final String access = o.getString("access_token");
            final String refresh = o.optString("refresh_token", "");
            final long expiresIn = o.optLong("expires_in", 1800);
            // A minute early, so a request is never sent with a token that expires on the way.
            return new Tokens(access, refresh.isEmpty() ? keepRefresh : refresh,
                    nowMs + Math.max(0, expiresIn - 60) * 1000L);
        } catch (final JSONException e) {
            throw new HaException("Home Assistant's token answer was not understood", 0);
        }
    }

    public Registration register(final String accessToken, final Device device, final String appVersion)
            throws IOException {
        final String payload;
        try {
            payload = new JSONObject()
                    .put("device_id", device.deviceId)
                    .put("app_id", APP_ID)
                    .put("app_name", "Find It")
                    .put("app_version", appVersion)
                    .put("device_name", device.name)
                    .put("manufacturer", device.manufacturer)
                    .put("model", device.model)
                    .put("os_name", "Find It")
                    .put("os_version", appVersion)
                    // No push token in app_data: Home Assistant then creates no notify service
                    // for a tag, which could only ever fail.
                    .put("supports_encryption", false)
                    .put("app_data", new JSONObject())
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        final String body = request("POST", this.baseUrl + "/api/mobile_app/registrations", payload,
                "application/json", "Bearer " + accessToken);
        try {
            final JSONObject o = new JSONObject(body);
            return new Registration(o.getString("webhook_id"), nonEmpty(o, "cloudhook_url"),
                    nonEmpty(o, "remote_ui_url"));
        } catch (final JSONException e) {
            throw new HaException("Home Assistant's registration answer was not understood", 0);
        }
    }

    /** The webhook message that moves the tracker. */
    static String locationMessage(final double latitude, final double longitude, final long accuracyM) {
        try {
            return new JSONObject().put("type", "update_location").put("data", new JSONObject()
                    .put("gps", new JSONArray().put(latitude).put(longitude))
                    // Home Assistant requires it, and treats 0 as "exact" - a lie for a crowd report.
                    .put("gps_accuracy", accuracyM > 0 ? accuracyM : 100))
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The "last seen" sensor: the tracker only says where, and a report can be hours old.
     * Registering again with the same unique id updates it, so this is safe to send every time.
     */
    static String lastSeenRegistration(final String name, final long timestampMs) {
        try {
            return new JSONObject().put("type", "register_sensor").put("data", new JSONObject()
                    .put("type", "sensor")
                    .put("unique_id", "last_seen")
                    .put("name", name)
                    .put("device_class", "timestamp")
                    .put("icon", "mdi:map-marker-radius")
                    .put("entity_category", "diagnostic")
                    .put("state", Instant.ofEpochMilli(timestampMs).toString()))
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static String lastSeenUpdate(final long timestampMs) {
        try {
            return new JSONObject().put("type", "update_sensor_states").put("data", new JSONArray()
                    .put(new JSONObject()
                            .put("type", "sensor")
                            .put("unique_id", "last_seen")
                            .put("icon", "mdi:map-marker-radius")
                            .put("state", Instant.ofEpochMilli(timestampMs).toString())))
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the battery's entities are called in Home Assistant, in the app's language. */
    public static final class BatteryNames {
        final String percent;
        final String level;
        final String low;

        public BatteryNames(final String percent, final String level, final String low) {
            this.percent = percent;
            this.level = level;
            this.low = low;
        }
    }

    /**
     * A tag's battery, as Home Assistant should show it: always whether it is low, and either a
     * measured percentage or the level in words.
     *
     * <p>Never a percentage nobody measured. An AirTag reports one of four levels, and "50 %"
     * made up from "medium" would be drawn on a graph as though it were a reading (AGENTS.md rule
     * 29). The low/normal sensor is there for both, because it is what an automation wants.
     *
     * @param percent     null when the source only gave a level
     * @param levelText   the level in words, used when there is no percentage
     * @param hadPercent  a percentage was sent before, so without one now it has to be cleared, or
     *                    the old number would stay up beside the new level
     * @param hadLevel    the same for the level in words
     */
    static List<String> batteryMessages(@Nullable final Integer percent, final String levelText,
                                        final boolean low, final boolean hadPercent,
                                        final boolean hadLevel, final BatteryNames names) {
        final List<String> messages = new ArrayList<>();
        try {
            if (percent != null || hadPercent) {
                messages.add(registerSensor(new JSONObject()
                        .put("type", "sensor")
                        .put("unique_id", "battery")
                        .put("name", names.percent)
                        .put("device_class", "battery")
                        .put("state_class", "measurement")
                        .put("unit_of_measurement", "%")
                        .put("icon", "mdi:battery")
                        .put("state", percent == null ? JSONObject.NULL : percent)));
            }
            if (percent == null || hadLevel) {
                messages.add(registerSensor(new JSONObject()
                        .put("type", "sensor")
                        .put("unique_id", "battery_state")
                        .put("name", names.level)
                        .put("icon", "mdi:battery")
                        .put("state", percent == null ? levelText : JSONObject.NULL)));
            }
            messages.add(registerSensor(new JSONObject()
                    .put("type", "binary_sensor")
                    .put("unique_id", "battery_low")
                    .put("name", names.low)
                    .put("device_class", "battery")
                    .put("icon", "mdi:battery-alert")
                    .put("state", low)));
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        return messages;
    }

    /**
     * Always a registration, never an update: Home Assistant treats registering a sensor it
     * already has as an update, and one it has lost is put back rather than refused.
     */
    private static String registerSensor(final JSONObject data) throws JSONException {
        return new JSONObject().put("type", "register_sensor")
                .put("data", data.put("entity_category", "diagnostic")).toString();
    }

    /** Sends a tag's battery to its webhook; see {@link #batteryMessages}. */
    public void sendBattery(final Registration registration, @Nullable final Integer percent,
                            final String levelText, final boolean low, final boolean hadPercent,
                            final boolean hadLevel, final BatteryNames names) throws IOException {
        this.sendToWebhook(registration,
                batteryMessages(percent, levelText, low, hadPercent, hadLevel, names));
    }

    /**
     * Sends a location, and the time it was seen, for one registered tag. Tries each webhook URL
     * in turn and returns once one has taken it.
     */
    public void sendLocation(final Registration registration, final double latitude,
                             final double longitude, final long accuracyM, final long timestampMs,
                             final String lastSeenName, final boolean sensorRegistered) throws IOException {
        this.sendToWebhook(registration, List.of(
                locationMessage(latitude, longitude, accuracyM),
                sensorRegistered ? lastSeenUpdate(timestampMs)
                        : lastSeenRegistration(lastSeenName, timestampMs)));
    }

    /** Every message to the first webhook URL that takes them all. */
    private void sendToWebhook(final Registration registration, final List<String> messages)
            throws IOException {
        IOException last = null;
        for (final String url : registration.webhookUrls(this.baseUrl)) {
            try {
                for (final String message : messages) {
                    request("POST", url, message, "application/json", null);
                }
                return;
            } catch (final IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("No webhook URL") : last;
    }

    private static String request(final String method, final String url, @Nullable final String body,
                                  final String contentType, @Nullable final String authorization)
            throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept", "application/json");
            if (authorization != null) {
                c.setRequestProperty("Authorization", authorization);
            }
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", contentType);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            final int status = c.getResponseCode();
            if (status >= 400) {
                throw new HaException("Home Assistant answered HTTP " + status, status);
            }
            try (InputStream in = c.getInputStream()) {
                return readAll(in);
            }
        } finally {
            c.disconnect();
        }
    }

    @Nullable
    private static String nonEmpty(final JSONObject o, final String key) {
        if (o.isNull(key)) {
            return null;
        }
        final String v = o.optString(key, "");
        return v.isEmpty() ? null : v;
    }

    private static String join(final String base, final String path) {
        return normaliseBaseUrl(base) + path;
    }

    private static String encode(final String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (final UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readAll(final InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
