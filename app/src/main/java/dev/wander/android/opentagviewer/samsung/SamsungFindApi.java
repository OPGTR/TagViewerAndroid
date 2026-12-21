package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.Map;

/**
 * The SmartThings Find website's own API, as {@code smartthingsfind.samsung.com} uses it: the
 * same requests the page makes, with the session cookie the person gets by signing in there.
 *
 * <p><b>Reverse-engineered, not published.</b> Ported from the Home Assistant integration
 * HA-SmartThings-Find (Vedeneb, and jeena's maintained fork), which has read these endpoints since
 * 2024. Samsung can change them without notice; when it does, this fails with a message rather
 * than a wrong location.
 *
 * <ul>
 *   <li>{@code GET chkLogin.do} - checks the session, and answers a CSRF token in the
 *   {@code _csrf} response header that every other call needs. It also resets the session's idle
 *   timeout.</li>
 *   <li>{@code POST device/getDeviceList.do} - SmartTags, phones, watches, earbuds.</li>
 *   <li>{@code POST dm/addOperation.do} - asks a device for a fresh location
 *   ({@code CHECK_CONNECTION_WITH_LOCATION}) or to ring ({@code RING}).</li>
 *   <li>{@code POST device/setLastSelect.do} - answers the device's recent operations, among them
 *   its last locations.</li>
 * </ul>
 *
 * <p>Blocking; call from a background thread. Tested on the JVM - see {@code SamsungFindApiTest}.
 */
public final class SamsungFindApi {

    public static final String SITE = "https://smartthingsfind.samsung.com";
    private static final int TIMEOUT_MS = 25_000;

    /** Battery words the site uses for a SmartTag, as percentages, as the integration maps them. */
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

    /** The session is over: only signing in again on the website helps. */
    public static final class SessionExpiredException extends IOException {
        public SessionExpiredException(final String message) {
            super(message);
        }
    }

    public static final class Device {
        public final String id;
        public final String userId;
        public final String name;
        /** {@code TAG} for a SmartTag; phones, watches and buds have their own codes. */
        public final String kind;
        public final String model;

        Device(final String id, final String userId, final String name, final String kind, final String model) {
            this.id = id;
            this.userId = userId;
            this.name = name;
            this.kind = kind;
            this.model = model;
        }

        public boolean isTag() {
            return "TAG".equals(this.kind);
        }
    }

    public static final class Location {
        public final double latitude;
        public final double longitude;
        public final long accuracyM;
        public final long timestampMs;
        public final int batteryPercent;

        Location(final double latitude, final double longitude, final long accuracyM,
                 final long timestampMs, final int batteryPercent) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.accuracyM = accuracyM;
            this.timestampMs = timestampMs;
            this.batteryPercent = batteryPercent;
        }
    }

    private final String site;
    private final String sessionCookie;
    @Nullable private String csrf;

    /** @param sessionCookie the website's {@code JSESSIONID}, from signing in there */
    public SamsungFindApi(final String sessionCookie) {
        this(SITE, sessionCookie);
    }

    /** For {@code SamsungFindApiTest}, against a fake site on 127.0.0.1. */
    SamsungFindApi(final String site, final String sessionCookie) {
        this.site = site;
        this.sessionCookie = sessionCookie;
    }

    /**
     * Checks the session and takes a fresh CSRF token. An expired session answers 200 with the
     * body "fail" and no token, which is why the header and not the status decides.
     */
    public void checkSession() throws IOException {
        final Response r = this.request("GET", "/chkLogin.do", null);
        final String token = r.header("_csrf");
        if (r.status != 200 || token == null || token.isEmpty()) {
            throw new SessionExpiredException("SmartThings Find session is not valid (HTTP " + r.status + ")");
        }
        this.csrf = token;
    }

    public List<Device> devices() throws IOException {
        final String body = this.post("/device/getDeviceList.do", "{}");
        return parseDevices(body);
    }

    /** Asks the device to report where it is now. Its answer arrives later, in {@link #lastLocation}. */
    public void requestLocation(final String deviceId, final String userId) throws IOException {
        this.post("/dm/addOperation.do", operation(deviceId, userId, "CHECK_CONNECTION_WITH_LOCATION", null));
    }

    public void ring(final String deviceId, final String userId, final boolean start) throws IOException {
        this.post("/dm/addOperation.do", operation(deviceId, userId, "RING", start ? "start" : "stop"));
    }

    /** The newest usable location among the device's recent operations, or null. */
    @Nullable
    public Location lastLocation(final String deviceId) throws IOException {
        final String payload;
        try {
            payload = new JSONObject().put("dvceId", deviceId).put("removeDevice", new JSONArray()).toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        return parseLocation(this.post("/device/setLastSelect.do", payload));
    }

    static String operation(final String deviceId, final String userId, final String operation,
                            @Nullable final String status) {
        try {
            final JSONObject o = new JSONObject()
                    .put("dvceId", deviceId)
                    .put("operation", operation)
                    .put("usrId", userId);
            if (status != null) {
                o.put("status", status);
            }
            return o.toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<Device> parseDevices(final String body) throws IOException {
        try {
            final JSONArray list = new JSONObject(body).getJSONArray("deviceList");
            final List<Device> devices = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                final JSONObject d = list.getJSONObject(i);
                final String id = d.optString("dvceID", "");
                if (id.isEmpty()) {
                    continue;
                }
                devices.add(new Device(id, d.optString("usrId", ""),
                        unescape(d.optString("modelName", id)),
                        d.optString("deviceTypeCode", ""),
                        d.optString("modelID", "")));
            }
            return devices;
        } catch (final JSONException e) {
            throw new IOException("SmartThings Find's device list was not understood", e);
        }
    }

    /**
     * Picks the newest location among the operations. Phones answer several (live, last known,
     * offline); a SmartTag usually one. Encrypted ones are skipped: the integration found them
     * older than the plain ones every time, and decrypting them needs a key exchange nobody has
     * documented.
     */
    @Nullable
    static Location parseLocation(final String body) throws IOException {
        final JSONArray ops;
        try {
            ops = new JSONObject(body).optJSONArray("operation");
        } catch (final JSONException e) {
            throw new IOException("SmartThings Find's location answer was not understood", e);
        }
        if (ops == null) {
            return null;
        }
        int battery = -1;
        Location best = null;
        for (int i = 0; i < ops.length(); i++) {
            final JSONObject op = ops.optJSONObject(i);
            if (op == null) {
                continue;
            }
            final String type = op.optString("oprnType", "");
            if ("CHECK_CONNECTION".equals(type) && op.has("battery")) {
                battery = batteryPercent(op.optString("battery", null));
            }
            if (!"LOCATION".equals(type) && !"LASTLOC".equals(type) && !"OFFLINE_LOC".equals(type)) {
                continue;
            }
            final JSONObject source;
            final String date;
            if (op.has("latitude")) {
                source = op;
                final JSONObject extra = op.optJSONObject("extra");
                date = extra == null ? null : extra.optString("gpsUtcDt", null);
            } else {
                final JSONObject enc = op.optJSONObject("encLocation");
                if (enc == null || enc.optBoolean("encrypted", false) || !enc.has("latitude")) {
                    continue;
                }
                source = enc;
                date = enc.optString("gpsUtcDt", null);
            }
            final long when = parseDate(date);
            if (when <= 0) {
                continue;
            }
            final double lat;
            final double lon;
            try {
                lat = Double.parseDouble(source.optString("latitude", ""));
                lon = Double.parseDouble(source.optString("longitude", ""));
            } catch (final NumberFormatException e) {
                continue;
            }
            if (best == null || when > best.timestampMs) {
                best = new Location(lat, lon, accuracy(source), when, -1);
            }
        }
        return best == null ? null
                : new Location(best.latitude, best.longitude, best.accuracyM, best.timestampMs, battery);
    }

    /** Horizontal and vertical uncertainty combined, as the integration does. */
    static long accuracy(final JSONObject o) {
        try {
            final double h = Double.parseDouble(o.optString("horizontalUncertainty", "0"));
            final double v = Double.parseDouble(o.optString("verticalUncertainty", "0"));
            return Math.round(Math.sqrt(h * h + v * v));
        } catch (final NumberFormatException e) {
            return 0;
        }
    }

    /** {@code yyyyMMddHHmmss}, in UTC. 0 when absent or unreadable. */
    static long parseDate(@Nullable final String raw) {
        if (raw == null || raw.isEmpty()) {
            return 0;
        }
        final SimpleDateFormat format = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        format.setLenient(false);
        try {
            return format.parse(raw).getTime();
        } catch (final ParseException e) {
            return 0;
        }
    }

    /**
     * Names arrive HTML-escaped twice ("Benedev&amp;#39;s S22"). Only the entities that occur in
     * device names, rather than an HTML parser.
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

    private String post(final String path, final String json) throws IOException {
        if (this.csrf == null) {
            this.checkSession();
        }
        Response r = this.request("POST", path + "?_csrf=" + this.csrf, json);
        if (r.status == 401 || r.status == 403 || r.status == 404 || "Logout".equals(r.body.trim())) {
            // A stale token first; the session itself only if a fresh token does not help.
            this.checkSession();
            r = this.request("POST", path + "?_csrf=" + this.csrf, json);
            if (r.status == 401 || r.status == 403 || r.status == 404 || "Logout".equals(r.body.trim())) {
                throw new SessionExpiredException("SmartThings Find refused " + path + " (HTTP " + r.status + ")");
            }
        }
        if (r.status >= 400) {
            throw new IOException("SmartThings Find answered HTTP " + r.status + " for " + path);
        }
        return r.body;
    }

    private static final class Response {
        final int status;
        final String body;
        final Map<String, List<String>> headers;

        Response(final int status, final String body, final Map<String, List<String>> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }

        @Nullable
        String header(final String name) {
            for (final Map.Entry<String, List<String>> e : this.headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }
    }

    private Response request(final String method, final String pathAndQuery, @Nullable final String json)
            throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(this.site + pathAndQuery).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setRequestProperty("Cookie", "JSESSIONID=" + this.sessionCookie);
            c.setRequestProperty("Accept", "application/json");
            if (json != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
            }
            final int status = c.getResponseCode();
            final InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            final String body = in == null ? "" : readAll(in);
            return new Response(status, body, c.getHeaderFields());
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(final InputStream in) throws IOException {
        try (InputStream stream = in) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = stream.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
