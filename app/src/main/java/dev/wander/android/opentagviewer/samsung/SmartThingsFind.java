package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Locale;
import java.util.TimeZone;
import java.util.HashMap;
import java.util.Map;

/**
 * SmartThings Find through the SmartThings API, with the tokens {@link SamsungAuth} obtained -
 * the same route the SmartThings app takes: a request to SmartThings Find's own "installed app"
 * on the account, which answers for it.
 *
 * <ul>
 *   <li>{@code /devices} - the account's SmartThings Find devices; SmartTags are {@code TRACKER}.
 *   The SmartThings device list adds the tags that one misses (the integration found third-party
 *   tags, and some accounts' SmartTags, only there).</li>
 *   <li>{@code /trackers/geolocation} - a tracker's last location, accuracy, time and battery.</li>
 *   <li>{@code /trackerapi} {@code PUT /trackers/{id}/ring} - start or stop a tag's sound.</li>
 * </ul>
 *
 * <p>Ported from the Home Assistant integration HA-SmartThings-Find (PixelShober's fork). Phones,
 * watches and earbuds are listed but have no location here: SmartThings Find gives them out only to
 * its website session, which this sign-in cannot open. Blocking; call from a background thread.
 */
public final class SmartThingsFind {

    static final String API = "https://api.smartthings.com";
    static final String AUTH_API = "https://auth.api.smartthings.com";
    static final String CLIENT_API = "https://client.smartthings.com";
    static final String FIND_PLUGIN = "com.samsung.android.plugin.fme";
    static final String TAG_TYPE = "x.com.st.d.tag";
    static final String APP_VERSION = "1.8.21.28";

    /** Where the tokens live between calls, and where renewed ones go. */
    public interface TokenStore {
        SamsungAuth.Tokens tokens() throws IOException;

        void renewed(SamsungAuth.Tokens tokens);

        @Nullable
        String installedAppId();

        void installedAppId(String id);

        String deviceId();
    }

    /** Renews tokens. Real: {@link SamsungAuth#refresh}; a seam for tests. */
    public interface Renewer {
        SamsungAuth.Tokens renew(SamsungAuth.Tokens tokens) throws IOException;
    }

    public static final class Device {
        public final String id;
        public final String name;
        /** {@code TRACKER} for a SmartTag; otherwise the kind of Galaxy device. */
        public final String kind;

        Device(final String id, final String name, final String kind) {
            this.id = id;
            this.name = name;
            this.kind = kind;
        }

        public boolean isTag() {
            return "TRACKER".equalsIgnoreCase(this.kind);
        }
    }

    public static final class Location {
        public final double latitude;
        public final double longitude;
        public final long accuracyM;
        public final long timestampMs;
        public final int batteryPercent;
        /**
         * Whether {@link #batteryPercent} is a number Samsung sent, rather than one standing in
         * for its words (FULL, MEDIUM, LOW, VERY_LOW): only a real one is shown as a percentage.
         */
        public final boolean batteryIsExact;

        Location(final double latitude, final double longitude, final long accuracyM,
                 final long timestampMs, final int batteryPercent) {
            this(latitude, longitude, accuracyM, timestampMs, batteryPercent, false);
        }

        Location(final double latitude, final double longitude, final long accuracyM,
                 final long timestampMs, final int batteryPercent, final boolean batteryIsExact) {
            this.latitude = latitude;
            this.longitude = longitude;
            this.accuracyM = accuracyM;
            this.timestampMs = timestampMs;
            this.batteryPercent = batteryPercent;
            this.batteryIsExact = batteryIsExact;
        }
    }

    private final TokenStore store;
    private final Renewer renewer;
    private final String api;
    private final String authApi;
    private final String clientApi;
    private final String correlation = UUID.randomUUID().toString();
    private final String language;

    public SmartThingsFind(final TokenStore store, final String language) {
        this(store, SamsungAuth::refresh, API, AUTH_API, CLIENT_API, language);
    }

    /** For {@code SmartThingsFindTest}, against a fake SmartThings on 127.0.0.1. */
    SmartThingsFind(final TokenStore store, final Renewer renewer, final String api, final String authApi,
                    final String clientApi, final String language) {
        this.store = store;
        this.renewer = renewer;
        this.api = api;
        this.authApi = authApi;
        this.clientApi = clientApi;
        this.language = language;
    }

    // ---- what the app asks ----

    public List<Device> devices() throws IOException {
        final JSONObject message = this.execute("GET", "/devices", null, null, null);
        final List<Device> devices = parseFindDevices(message);
        final Set<String> known = new HashSet<>();
        for (final Device d : devices) {
            known.add(d.id);
        }
        try {
            for (final Device tag : this.tagsFromDeviceApi()) {
                if (known.add(tag.id)) {
                    devices.add(tag);
                }
            }
        } catch (final IOException e) {
            // The main list is what matters; this only adds what it misses.
        }
        return devices;
    }

    @Nullable
    public Location location(final String deviceId) throws IOException {
        final JSONObject extra = new JSONObject();
        try {
            extra.put("stDids", deviceId);
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        return parseLocation(this.execute("GET", "/trackers/geolocation", null, extra, null), deviceId);
    }

    public void ring(final String deviceId, final boolean start) throws IOException {
        final JSONObject body = new JSONObject();
        try {
            body.put("command", start ? "start" : "stop");
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        this.execute("PUT", "/trackerapi", "/trackers/" + deviceId + "/ring", null, body);
    }

    // ---- parsing, tested on the JVM ----

    static List<Device> parseFindDevices(final JSONObject message) {
        final List<Device> devices = new ArrayList<>();
        final JSONArray list = message.optJSONArray("devices");
        if (list == null) {
            return devices;
        }
        for (int i = 0; i < list.length(); i++) {
            final JSONObject d = list.optJSONObject(i);
            if (d == null) {
                continue;
            }
            final String id = first(d, "stDid", "deviceId", "fmmDevId", "id");
            if (id == null) {
                continue;
            }
            final String kind = orElse(first(d, "locationType", "deviceType"), "");
            final String name = orElse(first(d, "stDevName", "fmmDevName", "deviceName", "name", "label"),
                    kind.isEmpty() ? id : kind + " " + id);
            devices.add(new Device(id, SamsungFindApi.unescape(name), kind));
        }
        return devices;
    }

    static List<Device> parseDeviceApiTags(final JSONObject page, @Nullable final String userId) {
        final List<Device> tags = new ArrayList<>();
        final JSONArray items = page.optJSONArray("items");
        if (items == null) {
            return tags;
        }
        for (int i = 0; i < items.length(); i++) {
            final JSONObject item = items.optJSONObject(i);
            if (item == null || !TAG_TYPE.equals(item.optString("ocfDeviceType"))) {
                continue;
            }
            final String id = item.optString("deviceId", "");
            if (id.isEmpty()) {
                continue;
            }
            // The account's own tags and tags shared with it - not other household members'.
            final JSONObject meta = item.optJSONObject("bleD2D") == null ? null
                    : item.optJSONObject("bleD2D").optJSONObject("metadata");
            if (meta != null && userId != null) {
                final JSONObject onboarded = meta.optJSONObject("onboardedBy");
                final String owner = onboarded == null ? null : onboarded.optString("saGuid", null);
                boolean member = false;
                final JSONObject shareable = meta.optJSONObject("shareable");
                if (shareable != null && shareable.optBoolean("enabled")) {
                    final JSONArray members = shareable.optJSONArray("members");
                    for (int m = 0; members != null && m < members.length(); m++) {
                        final JSONObject who = members.optJSONObject(m);
                        if (who != null && userId.equals(who.optString("saGuid"))) {
                            member = true;
                        }
                    }
                }
                if (owner != null && !owner.equals(userId) && !member) {
                    continue;
                }
            }
            tags.add(new Device(id, orElse(first(item, "label", "name"), id), "TRACKER"));
        }
        return tags;
    }

    /**
     * The device's location in a {@code /trackers/geolocation} answer.
     *
     * <p><b>Only the item for this device.</b> This used to fall back to the first item whenever
     * none matched the id, which with more than one tracker in the answer drew one tag at another
     * tag's position. A single unmatched item is still taken: that is the answer to a question
     * about one device, under an id spelled differently.
     *
     * <p><b>The newest of its locations, not the first.</b> The list's order is not documented,
     * and taking index 0 showed an older position whenever Samsung listed more than one. Equal
     * times go to the more accurate one. A time in seconds rather than milliseconds is converted.
     */
    @Nullable
    static Location parseLocation(final JSONObject message, final String deviceId) {
        final JSONArray items = message.optJSONArray("items");
        if (items == null || items.length() == 0) {
            return null;
        }
        JSONObject item = null;
        for (int i = 0; i < items.length(); i++) {
            final JSONObject candidate = items.optJSONObject(i);
            if (candidate != null && (deviceId.equals(candidate.optString("deviceId"))
                    || deviceId.equals(candidate.optString("stDid"))
                    || deviceId.equals(candidate.optString("fmmDevId")))) {
                item = candidate;
            }
        }
        if (item == null && items.length() == 1) {
            item = items.optJSONObject(0);
        }
        if (item == null || item.optInt("resultCode", 200) == 403) {
            return null;
        }
        final List<JSONObject> geos = new ArrayList<>();
        for (final String key : new String[] {"geolocations", "geoLocations", "geoLocation"}) {
            final Object v = item.opt(key);
            if (v instanceof JSONArray) {
                for (int i = 0; i < ((JSONArray) v).length(); i++) {
                    final JSONObject g = ((JSONArray) v).optJSONObject(i);
                    if (g != null) {
                        geos.add(g);
                    }
                }
            } else if (v instanceof JSONObject) {
                geos.add((JSONObject) v);
            }
            if (!geos.isEmpty()) {
                break;
            }
        }
        Location best = null;
        for (final JSONObject geo : geos) {
            final Location here = locationOf(geo, item);
            if (here != null && (best == null || here.timestampMs > best.timestampMs
                    || (here.timestampMs == best.timestampMs && here.accuracyM < best.accuracyM))) {
                best = here;
            }
        }
        return best;
    }

    @Nullable
    private static Location locationOf(final JSONObject geo, final JSONObject item) {
        final double lat;
        final double lon;
        try {
            lat = Double.parseDouble(geo.optString("latitude", ""));
            lon = Double.parseDouble(geo.optString("longitude", ""));
        } catch (final NumberFormatException e) {
            return null;
        }
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180
                || (lat == 0 && lon == 0)) {
            return null;
        }
        long when = 0;
        try {
            when = Long.parseLong(orElse(first(geo, "lastUpdateTime", "lastUpdateAt"), "0"));
        } catch (final NumberFormatException e) {
            // no time: kept as 0 and dropped below
        }
        if (when <= 0) {
            return null;
        }
        if (when < 100_000_000_000L) {
            // Seconds: no report is from before 1973 in milliseconds
            when *= 1000;
        }
        long accuracy = 0;
        try {
            accuracy = Math.round(Double.parseDouble(geo.optString("accuracy", "0")));
        } catch (final NumberFormatException e) {
            // unknown
        }
        String battery = first(geo, "battery", "batteryLevel");
        if (battery == null) {
            battery = first(item, "battery", "batteryLevel");
        }
        final int percent = SamsungFindApi.batteryPercent(battery);
        return new Location(lat, lon, accuracy, when, percent,
                percent >= 0 && battery != null && battery.trim().matches("\\d{1,3}"));
    }

    /**
     * Battery percentages of the account's SmartThings devices by name, lower-cased, from the
     * SmartThings device list with its status: a Galaxy phone, watch or earbuds that reports a
     * {@code battery} capability. SmartThings Find's own list has no battery for them, so this
     * is the only place it can come from; a device that does not report one is simply absent.
     */
    public Map<String, Integer> batteriesByName() throws IOException {
        final Map<String, Integer> batteries = new HashMap<>();
        String url = this.api + "/devices?includeStatus=true";
        while (url != null) {
            final JSONObject page = this.call("GET", url, null);
            batteries.putAll(parseBatteries(page));
            url = nextPage(page);
        }
        return batteries;
    }

    static Map<String, Integer> parseBatteries(final JSONObject page) {
        final Map<String, Integer> batteries = new HashMap<>();
        final JSONArray items = page.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            final JSONObject item = items.optJSONObject(i);
            if (item == null) {
                continue;
            }
            final Integer percent = batteryIn(item, 0);
            if (percent == null) {
                continue;
            }
            for (final String key : new String[] {"label", "name"}) {
                final String name = item.optString(key, "");
                if (!name.isEmpty()) {
                    batteries.put(nameKey(name), percent);
                }
            }
        }
        return batteries;
    }

    /** The name as compared: unescaped, trimmed and lower-cased. */
    public static String nameKey(final String name) {
        return SamsungFindApi.unescape(name).trim().toLowerCase(Locale.ROOT);
    }

    /**
     * A {@code battery} capability's value anywhere in a device's status - its exact nesting
     * differs between the device list and the status call ({@code components.main.battery.
     * battery.value}, or a list of components), so it is looked for rather than addressed.
     */
    @Nullable
    private static Integer batteryIn(final Object node, final int depth) {
        if (depth > 8) {
            return null;
        }
        if (node instanceof JSONObject) {
            final JSONObject o = (JSONObject) node;
            final JSONObject battery = o.optJSONObject("battery");
            if (battery != null) {
                final JSONObject inner = battery.optJSONObject("battery");
                final Object value = (inner != null ? inner : battery).opt("value");
                if (value instanceof Number) {
                    final int p = ((Number) value).intValue();
                    if (p >= 0 && p <= 100) {
                        return p;
                    }
                }
            }
            final JSONArray names = o.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                final Integer found = batteryIn(o.opt(names.optString(i)), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            final JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                final Integer found = batteryIn(a.opt(i), depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The installed app's answer: an envelope with its own status. */
    static JSONObject unwrap(final JSONObject response) throws IOException {
        final int status = response.optInt("statusCode", 200);
        final String error = response.optString("errorCode", "");
        if (status == 401 || "UnauthorizedError".equals(error)) {
            throw new Unauthorised();
        }
        if (status != 200) {
            throw new IOException("SmartThings Find answered " + status + (error.isEmpty() ? "" : " (" + error + ")"));
        }
        final Object message = response.opt("message");
        if (message instanceof JSONObject) {
            return (JSONObject) message;
        }
        if (message instanceof String) {
            try {
                return new JSONObject((String) message);
            } catch (final JSONException e) {
                throw new IOException("SmartThings Find's answer was not understood", e);
            }
        }
        return new JSONObject();
    }

    // ---- the transport ----

    /** A 401 from the API itself or inside the installed app's envelope: renew and try once more. */
    static final class Unauthorised extends IOException {
        Unauthorised() {
            super("SmartThings refused the token");
        }
    }

    private JSONObject execute(final String method, final String uri, @Nullable final String extraUri,
                               @Nullable final JSONObject extraParameters, @Nullable final JSONObject body)
            throws IOException {
        try {
            return unwrap(this.executeOnce(method, uri, extraUri, extraParameters, body));
        } catch (final Unauthorised e) {
            this.store.renewed(this.renewer.renew(this.store.tokens()));
            try {
                return unwrap(this.executeOnce(method, uri, extraUri, extraParameters, body));
            } catch (final Unauthorised again) {
                throw new SamsungFindApi.SessionExpiredException("SmartThings refused the renewed sign-in");
            }
        }
    }

    private JSONObject executeOnce(final String method, final String uri, @Nullable final String extraUri,
                                   @Nullable final JSONObject extraParameters, @Nullable final JSONObject body)
            throws IOException {
        final SamsungAuth.Tokens tokens = this.store.tokens();
        final String appId = this.installedApp();
        final JSONObject request;
        try {
            final JSONObject parameters = new JSONObject()
                    .put("requester", tokens.userId)
                    .put("requesterToken", tokens.accessToken)
                    .put("clientType", "aPlugin")
                    .put("clientVersion", "1")
                    .put("method", method)
                    .put("uri", uri)
                    .put("extraUri", extraUri == null ? JSONObject.NULL : extraUri)
                    .put("encodedHeaders", "")
                    .put("encodedBody", body == null ? "" : B64.encode(body.toString().getBytes(StandardCharsets.UTF_8)));
            if (extraParameters != null) {
                final JSONArray names = extraParameters.names();
                for (int i = 0; names != null && i < names.length(); i++) {
                    parameters.put(names.getString(i), extraParameters.get(names.getString(i)));
                }
            }
            request = new JSONObject()
                    .put("client", new JSONObject()
                            .put("displayMode", "LIGHT")
                            .put("language", this.language)
                            .put("mobileDeviceId", this.store.deviceId())
                            .put("os", "Android")
                            .put("samsungAccountId", tokens.userId)
                            .put("supportedTemplates", new JSONArray()
                                    .put("BASIC_V1").put("BASIC_V2").put("BASIC_V3").put("BASIC_V4")
                                    .put("BASIC_V5").put("BASIC_V6").put("BASIC_V7"))
                            .put("timeZoneOffset", timeZoneOffset())
                            .put("version", APP_VERSION))
                    .put("parameters", parameters);
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        return this.call("POST", this.api + "/installedapps/" + appId + "/execute", request.toString());
    }

    /** SmartThings Find's installed app on this account, found once and remembered. */
    private String installedApp() throws IOException {
        final String cached = this.store.installedAppId();
        if (cached != null) {
            return cached;
        }
        final JSONObject me = this.call("GET", this.authApi + "/users/me", null);
        final String userUuid = me.optString("uuid", "");
        String url = this.api + "/installedapps?allowed=true";
        String fallback = null;
        while (url != null) {
            final JSONObject page = this.call("GET", url, null);
            final JSONArray items = page.optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) {
                final JSONObject item = items.optJSONObject(i);
                final JSONObject ui = item == null ? null : item.optJSONObject("ui");
                if (ui == null || !FIND_PLUGIN.equals(ui.optString("pluginId"))) {
                    continue;
                }
                final String id = item.optString("installedAppId", "");
                final JSONObject owner = item.optJSONObject("owner");
                if (owner != null && userUuid.equals(owner.optString("ownerId"))) {
                    this.store.installedAppId(id);
                    return id;
                }
                if (fallback == null) {
                    fallback = id;
                }
            }
            url = nextPage(page);
        }
        if (fallback == null) {
            throw new IOException("SmartThings Find is not set up on this Samsung account");
        }
        this.store.installedAppId(fallback);
        return fallback;
    }

    private List<Device> tagsFromDeviceApi() throws IOException {
        final List<Device> tags = new ArrayList<>();
        final String userId = this.store.tokens().userId;
        String url = this.clientApi + "/devices?includeAllowedActions=true&includeMfuLocations=true"
                + "&includeUserDevices=false&excludeLocationDevices=false&includeGroups=true"
                + "&includeHidden=true&exclusiveToHidden=false";
        while (url != null) {
            final JSONObject page = this.call("GET", url, null);
            tags.addAll(parseDeviceApiTags(page, userId));
            url = nextPage(page);
        }
        return tags;
    }

    @Nullable
    private static String nextPage(final JSONObject page) {
        final JSONObject links = page.optJSONObject("_links");
        final JSONObject next = links == null ? null : links.optJSONObject("next");
        final String href = next == null ? "" : next.optString("href", "");
        return href.isEmpty() ? null : href;
    }

    private JSONObject call(final String method, final String url, @Nullable final String json) throws IOException {
        JSONObject answer = this.callOnce(method, url, json);
        if (answer == null) {
            this.store.renewed(this.renewer.renew(this.store.tokens()));
            answer = this.callOnce(method, url, json);
            if (answer == null) {
                throw new SamsungFindApi.SessionExpiredException("SmartThings refused the renewed sign-in");
            }
        }
        return answer;
    }

    /** Null on 401 or 403, for {@link #call} to renew. */
    @Nullable
    private JSONObject callOnce(final String method, final String url, @Nullable final String json) throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(25_000);
            c.setReadTimeout(25_000);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization", "Bearer " + this.store.tokens().accessToken);
            c.setRequestProperty("Accept", "application/vnd.smartthings+json;v=1");
            c.setRequestProperty("Accept-Language", this.language);
            c.setRequestProperty("User-Agent", "Android/OneApp/" + APP_VERSION + "/Main");
            c.setRequestProperty("X-St-Client-Appversion", APP_VERSION);
            c.setRequestProperty("X-St-Client-Os", "Android");
            c.setRequestProperty("X-St-Correlation", this.correlation);
            if (json != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
            }
            final int status = c.getResponseCode();
            if (status == 401 || status == 403) {
                return null;
            }
            final InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            final String body = in == null ? "" : SamsungAuth.readAll(in);
            if (status >= 400) {
                throw new IOException("SmartThings answered HTTP " + status);
            }
            try {
                return body.isEmpty() ? new JSONObject() : new JSONObject(body);
            } catch (final JSONException e) {
                throw new IOException("SmartThings' answer was not understood", e);
            }
        } finally {
            c.disconnect();
        }
    }

    static String timeZoneOffset() {
        final int minutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000;
        final int abs = Math.abs(minutes);
        return String.format(Locale.ROOT, "UTC%s%02d:%02d", minutes >= 0 ? "+" : "-", abs / 60, abs % 60);
    }

    @Nullable
    private static String first(final JSONObject o, final String... keys) {
        for (final String k : keys) {
            final String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return null;
    }

    private static String orElse(@Nullable final String v, final String fallback) {
        return v == null || v.isEmpty() ? fallback : v;
    }
}
