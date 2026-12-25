package dev.wander.android.opentagviewer.homeassistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.List;

import dev.wander.android.opentagviewer.source.FakeGooglefindServer;
import java.net.URI;

/** The Home Assistant client, against a fake instance on 127.0.0.1. */
public class HomeAssistantClientTest {

    private FakeGooglefindServer ha;

    @Before
    public void start() throws IOException {
        this.ha = new FakeGooglefindServer();
    }

    @After
    public void stop() throws IOException {
        this.ha.close();
    }

    private HomeAssistantClient client() {
        return new HomeAssistantClient(this.ha.url());
    }

    // --- the address ----------------------------------------------------------------------------

    @Test
    public void typedAddressesBecomeABaseUrl() {
        assertEquals("http://homeassistant.local:8123",
                HomeAssistantClient.normaliseBaseUrl(" homeassistant.local:8123/ "));
        assertEquals("https://x.ui.nabu.casa", HomeAssistantClient.normaliseBaseUrl("https://x.ui.nabu.casa//"));
        assertEquals("", HomeAssistantClient.normaliseBaseUrl("  "));
    }

    // --- signing in -----------------------------------------------------------------------------

    /**
     * Home Assistant accepts a redirect without fetching anything only when it shares the client
     * id's scheme and host - IndieAuth. Pinned, because breaking it presents as Home Assistant's
     * page saying "invalid redirect" with nothing here to explain why.
     */
    @Test
    public void theRedirectSharesTheClientIdsSchemeAndHost() throws Exception {
        final URI client = new URI(HomeAssistantClient.CLIENT_ID);
        final URI redirect = new URI(HomeAssistantClient.REDIRECT_URI);
        assertEquals(client.getScheme(), redirect.getScheme());
        assertEquals(client.getAuthority(), redirect.getAuthority());
        assertTrue(client.getPath().length() > 0);
    }

    @Test
    public void theAuthorizePageCarriesTheClientRedirectAndState() {
        final String url = this.client().authorizeUrl("abc123");
        assertTrue(url, url.startsWith(this.ha.url() + "/auth/authorize?response_type=code"));
        assertTrue(url, url.contains("client_id=http%3A%2F%2F127.0.0.1%3A47630%2Fopentagviewer%2F"));
        assertTrue(url, url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A47630%2Fopentagviewer%2Fcallback"));
        assertTrue(url, url.contains("state=abc123"));
    }

    @Test
    public void theCodeIsTakenOnlyFromOurRedirectWithTheRightState() {
        final String ok = HomeAssistantClient.REDIRECT_URI + "?code=c%2F1&state=s1";
        assertEquals("c/1", HomeAssistantClient.codeFromRedirect(ok, "s1"));
        assertNull("another state", HomeAssistantClient.codeFromRedirect(ok, "s2"));
        assertNull("another page", HomeAssistantClient.codeFromRedirect("http://evil/cb?code=x&state=s1", "s1"));
        assertNull("no code", HomeAssistantClient.codeFromRedirect(HomeAssistantClient.REDIRECT_URI + "?state=s1", "s1"));
    }

    @Test
    public void theCodeIsExchangedForTokens() throws Exception {
        this.ha.answer("/auth/token", 200,
                "{\"access_token\":\"A\",\"refresh_token\":\"R\",\"expires_in\":1800,\"token_type\":\"Bearer\"}");
        final HomeAssistantClient.Tokens tokens = this.client().exchangeCode("CODE", 1_000_000L);
        assertEquals("A", tokens.accessToken);
        assertEquals("R", tokens.refreshToken);
        assertEquals(1_000_000L + 1740_000L, tokens.expiresAtMs);
        final FakeGooglefindServer.Request r = this.ha.lastRequest();
        assertEquals("POST", r.method);
        assertTrue(r.headers.get("content-type").startsWith("application/x-www-form-urlencoded"));
        assertTrue(r.body, r.body.contains("grant_type=authorization_code"));
        assertTrue(r.body, r.body.contains("code=CODE"));
        assertTrue(r.body, r.body.contains("client_id=http%3A%2F%2F127.0.0.1"));
    }

    /** A refresh answer carries no new refresh token; the old one is kept. */
    @Test
    public void aRefreshKeepsTheRefreshToken() throws Exception {
        this.ha.answer("/auth/token", 200, "{\"access_token\":\"A2\",\"expires_in\":1800}");
        final HomeAssistantClient.Tokens tokens = this.client().refresh("R", 0L);
        assertEquals("A2", tokens.accessToken);
        assertEquals("R", tokens.refreshToken);
        assertTrue(this.ha.lastRequest().body.contains("grant_type=refresh_token"));
    }

    @Test
    public void aRevokedSignInSaysSo() {
        this.ha.answer("/auth/token", 400, "{\"error\":\"invalid_grant\"}");
        final HomeAssistantClient.HaException e = assertThrows(HomeAssistantClient.HaException.class,
                () -> this.client().refresh("R", 0L));
        assertTrue(e.needsSignIn());
    }

    // --- registering a tag ----------------------------------------------------------------------

    @Test
    public void aTagIsRegisteredAsAMobileAppDevice() throws Exception {
        this.ha.answer("/api/mobile_app/registrations", 201,
                "{\"webhook_id\":\"W1\",\"cloudhook_url\":null,\"remote_ui_url\":\"https://r.ui.nabu.casa\",\"secret\":null}");
        final HomeAssistantClient.Registration reg = this.client().register("ACCESS",
                new HomeAssistantClient.Device("opentagviewer_1", "Sac à dos", "Apple", "AirTag"), "1.2.0");
        assertEquals("W1", reg.webhookId);
        assertNull(reg.cloudhookUrl);
        assertEquals("https://r.ui.nabu.casa", reg.remoteUiUrl);

        final FakeGooglefindServer.Request r = this.ha.lastRequest();
        assertEquals("Bearer ACCESS", r.headers.get("authorization"));
        final JSONObject sent = new JSONObject(r.body);
        assertEquals("opentagviewer_1", sent.getString("device_id"));
        assertEquals("Sac à dos", sent.getString("device_name"));
        assertEquals("AirTag", sent.getString("model"));
        assertEquals(false, sent.getBoolean("supports_encryption"));
        // No push token: Home Assistant would otherwise create a notify service per tag.
        assertEquals(0, sent.getJSONObject("app_data").length());
    }

    @Test
    public void aRegistrationSurvivesStorage() {
        final HomeAssistantClient.Registration reg =
                new HomeAssistantClient.Registration("W1", "https://hooks.nabu.casa/x", null);
        final HomeAssistantClient.Registration back = HomeAssistantClient.Registration.fromJson(reg.toJson());
        assertEquals("W1", back.webhookId);
        assertEquals("https://hooks.nabu.casa/x", back.cloudhookUrl);
        assertNull(back.remoteUiUrl);
        assertNull(HomeAssistantClient.Registration.fromJson("not json"));
    }

    // --- sending locations ----------------------------------------------------------------------

    @Test
    public void webhookUrlsGoCloudFirstThenRemoteThenTheTypedAddress() {
        final HomeAssistantClient.Registration reg = new HomeAssistantClient.Registration(
                "W1", "https://hooks.nabu.casa/abc", "https://r.ui.nabu.casa/");
        assertEquals(List.of("https://hooks.nabu.casa/abc", "https://r.ui.nabu.casa/api/webhook/W1",
                "http://ha:8123/api/webhook/W1"), reg.webhookUrls("http://ha:8123"));
    }

    @Test
    public void aLocationAndItsTimeGoToTheWebhook() throws Exception {
        this.ha.answer("/api/webhook/W1", 200, "{}");
        this.client().sendLocation(new HomeAssistantClient.Registration("W1", null, null),
                48.85, 2.35, 25, 1_798_200_000_000L, "Last seen", false);
        final List<FakeGooglefindServer.Request> requests = this.ha.requests();
        assertEquals(2, requests.size());
        final JSONObject location = new JSONObject(requests.get(0).body);
        assertEquals("update_location", location.getString("type"));
        assertEquals(48.85, location.getJSONObject("data").getJSONArray("gps").getDouble(0), 1e-9);
        assertEquals(25, location.getJSONObject("data").getInt("gps_accuracy"));
        assertTrue("no token on a webhook", requests.get(0).headers.get("authorization") == null);
        final JSONObject sensor = new JSONObject(requests.get(1).body);
        assertEquals("register_sensor", sensor.getString("type"));
        assertEquals("timestamp", sensor.getJSONObject("data").getString("device_class"));
        assertEquals("2026-12-25T12:00:00Z", sensor.getJSONObject("data").getString("state"));
    }

    @Test
    public void onceRegisteredTheSensorIsOnlyUpdated() throws Exception {
        this.ha.answer("/api/webhook/W1", 200, "{}");
        this.client().sendLocation(new HomeAssistantClient.Registration("W1", null, null),
                1, 2, 0, 0, "Last seen", true);
        assertEquals("update_sensor_states", new JSONObject(this.ha.lastRequest().body).getString("type"));
    }

    /** Home Assistant treats 0 as exact, which a crowd-sourced report never is. */
    @Test
    public void anUnknownAccuracyIsNotSentAsExact() throws Exception {
        final JSONObject m = new JSONObject(HomeAssistantClient.locationMessage(1, 2, 0));
        assertEquals(100, m.getJSONObject("data").getInt("gps_accuracy"));
    }

    @Test
    public void anUnreachableCloudhookFallsBackToTheTypedAddress() throws Exception {
        this.ha.answer("/api/webhook/W1", 200, "{}");
        this.client().sendLocation(new HomeAssistantClient.Registration("W1",
                        this.ha.url() + "/nowhere", null), 1, 2, 10, 0, "Last seen", true);
        assertTrue(this.ha.lastRequest().target.equals("/api/webhook/W1"));
    }

    // --- the battery ----------------------------------------------------------------------------

    private static final HomeAssistantClient.BatteryNames NAMES =
            new HomeAssistantClient.BatteryNames("Battery", "Battery level", "Battery low");

    private static JSONObject sensor(final String message) throws Exception {
        final JSONObject m = new JSONObject(message);
        assertEquals("register_sensor", m.getString("type"));
        return m.getJSONObject("data");
    }

    /** What Home Assistant needs to draw it as a battery rather than as a bare number. */
    @Test
    public void aMeasuredBatteryIsAPercentageAndWhetherItIsLow() throws Exception {
        final List<String> messages =
                HomeAssistantClient.batteryMessages(82, "full", false, false, false, NAMES);
        assertEquals(2, messages.size());
        final JSONObject percent = sensor(messages.get(0));
        assertEquals("sensor", percent.getString("type"));
        assertEquals("battery", percent.getString("device_class"));
        assertEquals("%", percent.getString("unit_of_measurement"));
        assertEquals(82, percent.getInt("state"));
        final JSONObject low = sensor(messages.get(1));
        assertEquals("binary_sensor", low.getString("type"));
        assertEquals("battery", low.getString("device_class"));
        assertEquals(false, low.getBoolean("state"));
    }

    /** An AirTag gives a level, so no percentage appears anywhere (AGENTS.md rule 29). */
    @Test
    public void aBatteryKnownOnlyAsALevelIsNeverAPercentage() throws Exception {
        final List<String> messages =
                HomeAssistantClient.batteryMessages(null, "low", true, false, false, NAMES);
        assertEquals(2, messages.size());
        final JSONObject level = sensor(messages.get(0));
        assertEquals("battery_state", level.getString("unique_id"));
        assertEquals("low", level.getString("state"));
        assertTrue(level.isNull("unit_of_measurement"));
        assertEquals(true, sensor(messages.get(1)).getBoolean("state"));
    }

    /** A source that changes kind must not leave its old answer up beside the new one. */
    @Test
    public void theKindOfReadingThatStoppedComingIsCleared() throws Exception {
        final List<String> toLevel =
                HomeAssistantClient.batteryMessages(null, "low", true, true, false, NAMES);
        assertEquals("battery", sensor(toLevel.get(0)).getString("unique_id"));
        assertTrue(sensor(toLevel.get(0)).isNull("state"));
        final List<String> toPercent =
                HomeAssistantClient.batteryMessages(90, "full", false, false, true, NAMES);
        assertEquals("battery_state", sensor(toPercent.get(1)).getString("unique_id"));
        assertTrue(sensor(toPercent.get(1)).isNull("state"));
    }

    @Test
    public void theBatteryGoesToTheTagsWebhook() throws Exception {
        this.ha.answer("/api/webhook/W1", 200, "{}");
        this.client().sendBattery(new HomeAssistantClient.Registration("W1", null, null),
                50, "medium", false, false, false, NAMES);
        assertEquals(2, this.ha.requests().size());
        assertEquals("/api/webhook/W1", this.ha.lastRequest().target);
    }
}
