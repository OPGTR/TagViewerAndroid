package dev.wander.android.opentagviewer.samsung;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import dev.wander.android.opentagviewer.source.FakeGooglefindServer;
import java.util.Map;

/** SmartThings Find through the SmartThings API, against a fake SmartThings on 127.0.0.1. */
public class SmartThingsFindTest {

    private FakeGooglefindServer st;
    private final Store store = new Store();
    private int renewals = 0;

    private static final class Store implements SmartThingsFind.TokenStore {
        SamsungAuth.Tokens tokens = new SamsungAuth.Tokens("ACC", "REF", "user1", "https://auth");
        String app;

        @Override
        public SamsungAuth.Tokens tokens() {
            return this.tokens;
        }

        @Override
        public void renewed(final SamsungAuth.Tokens t) {
            this.tokens = t;
        }

        @Override
        public String installedAppId() {
            return this.app;
        }

        @Override
        public void installedAppId(final String id) {
            this.app = id;
        }

        @Override
        public String deviceId() {
            return "dev1";
        }
    }

    @Before
    public void start() throws Exception {
        this.st = new FakeGooglefindServer();
        this.st.answer("/users/me", 200, "{\"uuid\":\"uuid-me\"}");
        this.st.answer("/installedapps", 200, "{\"items\":["
                + "{\"installedAppId\":\"other\",\"ui\":{\"pluginId\":\"something.else\"}},"
                + "{\"installedAppId\":\"theirs\",\"ui\":{\"pluginId\":\"com.samsung.android.plugin.fme\"},\"owner\":{\"ownerId\":\"uuid-other\"}},"
                + "{\"installedAppId\":\"mine\",\"ui\":{\"pluginId\":\"com.samsung.android.plugin.fme\"},\"owner\":{\"ownerId\":\"uuid-me\"}}]}");
        this.st.answer("/devices", 200, "{\"items\":[]}");
    }

    @After
    public void stop() throws IOException {
        this.st.close();
    }

    private SmartThingsFind client() {
        return new SmartThingsFind(this.store, t -> {
            this.renewals++;
            return new SamsungAuth.Tokens("ACC2", "REF2", t.userId, t.authServerUrl);
        }, this.st.url(), this.st.url(), this.st.url(), "fr-FR");
    }

    private static String envelope(final String message) {
        return "{\"statusCode\":200,\"message\":" + message + "}";
    }

    @Test
    public void theAccountsOwnFindAppIsUsedAndRemembered() throws Exception {
        this.st.answer("/installedapps/mine/execute", 200, envelope("{\"devices\":[]}"));
        this.client().devices();
        assertEquals("mine", this.store.app);
        final FakeGooglefindServer.Request execute = this.st.requests().stream()
                .filter(r -> r.target.startsWith("/installedapps/mine/execute")).findFirst().get();
        assertEquals("Bearer ACC", execute.headers.get("authorization"));
        final JSONObject body = new JSONObject(execute.body);
        assertEquals("/devices", body.getJSONObject("parameters").getString("uri"));
        assertEquals("user1", body.getJSONObject("parameters").getString("requester"));
        assertEquals("dev1", body.getJSONObject("client").getString("mobileDeviceId"));
    }

    @Test
    public void devicesAreListedWithTagsMarked() throws Exception {
        this.st.answer("/installedapps/mine/execute", 200, envelope("{\"devices\":["
                + "{\"stDid\":\"tag-1\",\"stDevName\":\"Cl&amp;#39;s\",\"locationType\":\"TRACKER\"},"
                + "{\"stDid\":\"phone-1\",\"stDevName\":\"Galaxy S25\",\"locationType\":\"PHONE\"},"
                + "{\"stDevName\":\"no id\"}]}"));
        this.st.answer("/devices", 200, "{\"items\":["
                + "{\"deviceId\":\"tag-2\",\"label\":\"Vélo\",\"ocfDeviceType\":\"x.com.st.d.tag\","
                + "\"bleD2D\":{\"metadata\":{\"onboardedBy\":{\"saGuid\":\"user1\"}}}},"
                + "{\"deviceId\":\"tag-3\",\"label\":\"Somebody else's\",\"ocfDeviceType\":\"x.com.st.d.tag\","
                + "\"bleD2D\":{\"metadata\":{\"onboardedBy\":{\"saGuid\":\"user9\"}}}},"
                + "{\"deviceId\":\"tv\",\"label\":\"TV\",\"ocfDeviceType\":\"oic.d.tv\"}]}");
        final List<SmartThingsFind.Device> devices = this.client().devices();
        assertEquals(3, devices.size());
        assertEquals("Cl's", devices.get(0).name);
        assertTrue(devices.get(0).isTag());
        assertEquals("PHONE", devices.get(1).kind);
        assertEquals("tag-2", devices.get(2).id);
        assertTrue(devices.get(2).isTag());
    }

    @Test
    public void aTagsLocationIsRead() throws Exception {
        this.st.answer("/installedapps/mine/execute", 200, envelope("{\"items\":[{\"stDid\":\"tag-1\","
                + "\"geolocations\":[{\"latitude\":\"48.85\",\"longitude\":\"2.35\",\"accuracy\":\"12.6\","
                + "\"lastUpdateTime\":\"1798200000000\",\"battery\":\"MEDIUM\"}]}]}"));
        final SmartThingsFind.Location location = this.client().location("tag-1");
        assertEquals(48.85, location.latitude, 1e-9);
        assertEquals(13, location.accuracyM);
        assertEquals(1798200000000L, location.timestampMs);
        assertEquals(50, location.batteryPercent);
        final JSONObject parameters = new JSONObject(this.st.lastRequest().body).getJSONObject("parameters");
        assertEquals("/trackers/geolocation", parameters.getString("uri"));
        assertEquals("tag-1", parameters.getString("stDids"));
    }

    /** The newest position, not whichever Samsung listed first. */
    @Test
    public void theNewestOfSeveralLocationsIsTaken() throws Exception {
        final SmartThingsFind.Location location = SmartThingsFind.parseLocation(new JSONObject(
                "{\"items\":[{\"stDid\":\"t\",\"geolocations\":["
                        + "{\"latitude\":\"10\",\"longitude\":\"10\",\"accuracy\":\"5\",\"lastUpdateTime\":\"1798000000000\"},"
                        + "{\"latitude\":\"48.08\",\"longitude\":\"7.33\",\"accuracy\":\"30\",\"lastUpdateTime\":\"1798200000000\"},"
                        + "{\"latitude\":\"20\",\"longitude\":\"20\",\"accuracy\":\"5\",\"lastUpdateTime\":\"1798100000000\"}]}]}"), "t");
        assertEquals(48.08, location.latitude, 1e-9);
        assertEquals(1798200000000L, location.timestampMs);
    }

    /** Equal times: the more accurate one. */
    @Test
    public void equalTimesGoToTheMoreAccurate() throws Exception {
        final SmartThingsFind.Location location = SmartThingsFind.parseLocation(new JSONObject(
                "{\"items\":[{\"stDid\":\"t\",\"geolocations\":["
                        + "{\"latitude\":\"1\",\"longitude\":\"1\",\"accuracy\":\"900\",\"lastUpdateTime\":\"1798200000000\"},"
                        + "{\"latitude\":\"2\",\"longitude\":\"2\",\"accuracy\":\"15\",\"lastUpdateTime\":\"1798200000000\"}]}]}"), "t");
        assertEquals(2, location.latitude, 1e-9);
    }

    /** Another tracker's item must never be read as this one's position. */
    @Test
    public void anotherTrackersItemIsNotThisOnesLocation() throws Exception {
        assertNull(SmartThingsFind.parseLocation(new JSONObject("{\"items\":["
                + "{\"stDid\":\"other-1\",\"geolocations\":[{\"latitude\":\"1\",\"longitude\":\"1\",\"lastUpdateTime\":\"1798200000000\"}]},"
                + "{\"stDid\":\"other-2\",\"geolocations\":[{\"latitude\":\"2\",\"longitude\":\"2\",\"lastUpdateTime\":\"1798200000000\"}]}]}"), "mine"));
        // One item, under a differently spelled id, is still the answer to the question asked
        assertEquals(1, SmartThingsFind.parseLocation(new JSONObject("{\"items\":["
                + "{\"deviceId\":\"MINE\",\"geolocations\":[{\"latitude\":\"1\",\"longitude\":\"1\",\"lastUpdateTime\":\"1798200000000\"}]}]}"),
                "mine").latitude, 1e-9);
    }

    @Test
    public void aTimeInSecondsIsConvertedAndZeroZeroIsNoPosition() throws Exception {
        assertEquals(1798200000000L, SmartThingsFind.parseLocation(new JSONObject("{\"items\":[{\"stDid\":\"t\","
                + "\"geolocations\":[{\"latitude\":\"48\",\"longitude\":\"7\",\"lastUpdateTime\":\"1798200000\"}]}]}"), "t").timestampMs);
        assertNull(SmartThingsFind.parseLocation(new JSONObject("{\"items\":[{\"stDid\":\"t\","
                + "\"geolocations\":[{\"latitude\":\"0\",\"longitude\":\"0\",\"lastUpdateTime\":\"1798200000000\"}]}]}"), "t"));
    }

    @Test
    public void aBatteryWordIsNotTakenForAMeasuredPercentage() throws Exception {
        final String geo = "{\"items\":[{\"stDid\":\"t\",\"geolocations\":[{\"latitude\":\"48\","
                + "\"longitude\":\"7\",\"lastUpdateTime\":\"1798200000000\",\"battery\":\"%s\"}]}]}";
        final SmartThingsFind.Location word = SmartThingsFind.parseLocation(
                new JSONObject(String.format(geo, "VERY_LOW")), "t");
        assertEquals(5, word.batteryPercent);
        assertFalse(word.batteryIsExact);
        final SmartThingsFind.Location number = SmartThingsFind.parseLocation(
                new JSONObject(String.format(geo, "64")), "t");
        assertEquals(64, number.batteryPercent);
        assertTrue(number.batteryIsExact);
    }

    @Test
    public void batteriesAreFoundByNameWhereverTheStatusNestsThem() throws Exception {
        final Map<String, Integer> batteries = SmartThingsFind.parseBatteries(new JSONObject("{\"items\":["
                + "{\"label\":\"Galaxy Buds+\",\"components\":[{\"id\":\"main\",\"capabilities\":[{\"id\":\"battery\"}],"
                + "\"status\":{\"battery\":{\"battery\":{\"value\":64,\"unit\":\"%\"}}}}]},"
                + "{\"label\":\"Watch7 de Thibaut\",\"status\":{\"components\":{\"main\":{\"battery\":{\"battery\":{\"value\":38}}}}}},"
                + "{\"label\":\"Lampe\",\"components\":[{\"id\":\"main\"}]}]}"));
        assertEquals(Integer.valueOf(64), batteries.get(SmartThingsFind.nameKey("Galaxy Buds+")));
        assertEquals(Integer.valueOf(38), batteries.get("watch7 de thibaut"));
        assertNull(batteries.get("lampe"));
    }

    @Test
    public void noAllowedLocationIsNull() throws Exception {
        assertNull(SmartThingsFind.parseLocation(new JSONObject("{\"items\":[{\"stDid\":\"t\",\"resultCode\":403}]}"), "t"));
        assertNull(SmartThingsFind.parseLocation(new JSONObject("{\"items\":[]}"), "t"));
        assertNull(SmartThingsFind.parseLocation(new JSONObject(
                "{\"items\":[{\"stDid\":\"t\",\"geolocations\":[{\"latitude\":\"1\",\"longitude\":\"2\"}]}]}"), "t"));
    }

    @Test
    public void ringingSendsTheCommandAsTheBody() throws Exception {
        this.st.answer("/installedapps/mine/execute", 200, envelope("{}"));
        this.client().ring("tag-1", true);
        final JSONObject parameters = new JSONObject(this.st.lastRequest().body).getJSONObject("parameters");
        assertEquals("PUT", parameters.getString("method"));
        assertEquals("/trackers/tag-1/ring", parameters.getString("extraUri"));
        assertEquals("{\"command\":\"start\"}", new String(Base64.getDecoder().decode(
                parameters.getString("encodedBody")), StandardCharsets.UTF_8));
    }

    /** An expired access token inside the envelope is renewed once, and the call made again. */
    @Test
    public void anExpiredTokenIsRenewedOnce() {
        this.st.answer("/installedapps/mine/execute", 200, "{\"statusCode\":401,\"errorCode\":\"UnauthorizedError\"}");
        assertThrows(SamsungFindApi.SessionExpiredException.class, () -> this.client().location("tag-1"));
        assertEquals(1, this.renewals);
        assertEquals("ACC2", this.store.tokens.accessToken);
        assertEquals("REF2", this.store.tokens.refreshToken);
    }

    @Test
    public void anAccountWithoutFindSaysSo() {
        this.st.answer("/installedapps", 200, "{\"items\":[]}");
        final IOException e = assertThrows(IOException.class, () -> this.client().devices());
        assertTrue(e.getMessage(), e.getMessage().contains("not set up"));
    }
}
