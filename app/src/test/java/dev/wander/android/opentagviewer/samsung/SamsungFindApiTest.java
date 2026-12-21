package dev.wander.android.opentagviewer.samsung;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import dev.wander.android.opentagviewer.source.FakeGooglefindServer;

/** The SmartThings Find website client, against a fake site on 127.0.0.1. */
public class SamsungFindApiTest {

    private FakeGooglefindServer site;

    @Before
    public void start() throws IOException {
        this.site = new FakeGooglefindServer();
    }

    @After
    public void stop() throws IOException {
        this.site.close();
    }

    private SamsungFindApi api() {
        return new SamsungFindApi(this.site.url(), "SESSION123");
    }

    private void signedIn() {
        this.site.answer("/chkLogin.do", 200, "ok", Map.of("_csrf", "CSRF1"));
    }

    // --- the session ----------------------------------------------------------------------------

    @Test
    public void theSessionTravelsAsTheCookieAndTheTokenComesFromTheHeader() throws Exception {
        this.signedIn();
        this.site.answer("/device/getDeviceList.do", 200, "{\"deviceList\":[]}");
        this.api().devices();
        final List<FakeGooglefindServer.Request> requests = this.site.requests();
        assertEquals("/chkLogin.do", requests.get(0).target);
        assertEquals("JSESSIONID=SESSION123", requests.get(0).headers.get("cookie"));
        assertEquals("/device/getDeviceList.do?_csrf=CSRF1", requests.get(1).target);
        assertEquals("POST", requests.get(1).method);
    }

    /** An expired session answers 200 "fail" with no token: the header decides, not the status. */
    @Test
    public void noTokenMeansTheSessionIsOver() {
        this.site.answer("/chkLogin.do", 200, "fail");
        assertThrows(SamsungFindApi.SessionExpiredException.class, () -> this.api().checkSession());
    }

    @Test
    public void aRefusedCallIsRetriedOnceWithAFreshTokenThenReportedAsExpired() {
        this.signedIn();
        this.site.answer("/device/getDeviceList.do", 401, "Logout");
        assertThrows(SamsungFindApi.SessionExpiredException.class, () -> this.api().devices());
        long checks = this.site.requests().stream().filter(r -> r.target.equals("/chkLogin.do")).count();
        assertEquals(2, checks);
    }

    // --- devices --------------------------------------------------------------------------------

    @Test
    public void devicesAreReadAndTheirDoublyEscapedNamesUnescaped() throws Exception {
        this.signedIn();
        this.site.answer("/device/getDeviceList.do", 200, "{\"deviceList\":["
                + "{\"dvceID\":\"d1\",\"usrId\":\"u1\",\"modelName\":\"Benedev&amp;#39;s S22\","
                + "\"deviceTypeCode\":\"PHONE\",\"modelID\":\"SM-S901B\"},"
                + "{\"dvceID\":\"d2\",\"usrId\":\"u1\",\"modelName\":\"Keys\",\"deviceTypeCode\":\"TAG\"},"
                + "{\"modelName\":\"no id, skipped\"}]}");
        final List<SamsungFindApi.Device> devices = this.api().devices();
        assertEquals(2, devices.size());
        assertEquals("Benedev's S22", devices.get(0).name);
        assertEquals("u1", devices.get(0).userId);
        assertTrue(devices.get(1).isTag());
    }

    @Test
    public void askingForALocationSendsTheOperationTheWebsiteSends() throws Exception {
        this.signedIn();
        this.site.answer("/dm/addOperation.do", 200, "{}");
        this.api().requestLocation("d2", "u1");
        final String body = this.site.lastRequest().body;
        assertTrue(body, body.contains("\"operation\":\"CHECK_CONNECTION_WITH_LOCATION\""));
        assertTrue(body, body.contains("\"dvceId\":\"d2\""));
        assertTrue(body, body.contains("\"usrId\":\"u1\""));
    }

    @Test
    public void ringingStartsAndStops() throws Exception {
        this.signedIn();
        this.site.answer("/dm/addOperation.do", 200, "{}");
        this.api().ring("d2", "u1", true);
        assertTrue(this.site.lastRequest().body.contains("\"status\":\"start\""));
        this.api().ring("d2", "u1", false);
        assertTrue(this.site.lastRequest().body.contains("\"status\":\"stop\""));
    }

    // --- locations ------------------------------------------------------------------------------

    @Test
    public void theNewestPlainLocationWinsAndEncryptedOnesAreSkipped() throws Exception {
        this.signedIn();
        this.site.answer("/device/setLastSelect.do", 200, "{\"operation\":["
                + "{\"oprnType\":\"LASTLOC\",\"latitude\":\"48.1\",\"longitude\":\"2.1\","
                + "\"horizontalUncertainty\":\"30\",\"verticalUncertainty\":\"40\","
                + "\"extra\":{\"gpsUtcDt\":\"20261220100000\"}},"
                + "{\"oprnType\":\"LOCATION\",\"latitude\":\"48.2\",\"longitude\":\"2.2\","
                + "\"extra\":{\"gpsUtcDt\":\"20261221080000\"}},"
                + "{\"oprnType\":\"OFFLINE_LOC\",\"encLocation\":{\"encrypted\":true,\"gpsUtcDt\":\"20261221090000\"}},"
                + "{\"oprnType\":\"CHECK_CONNECTION\",\"battery\":\"MEDIUM\"}]}");
        final SamsungFindApi.Location location = this.api().lastLocation("d2");
        assertEquals(48.2, location.latitude, 1e-9);
        assertEquals(2.2, location.longitude, 1e-9);
        assertEquals(SamsungFindApi.parseDate("20261221080000"), location.timestampMs);
        assertEquals(50, location.batteryPercent);
    }

    @Test
    public void aPlainEncLocationIsUsedAndItsUncertaintyCombined() throws Exception {
        final SamsungFindApi.Location location = SamsungFindApi.parseLocation("{\"operation\":["
                + "{\"oprnType\":\"OFFLINE_LOC\",\"encLocation\":{\"encrypted\":false,"
                + "\"latitude\":\"45.0\",\"longitude\":\"5.0\",\"gpsUtcDt\":\"20261201120000\","
                + "\"horizontalUncertainty\":\"30\",\"verticalUncertainty\":\"40\"}}]}");
        assertEquals(45.0, location.latitude, 1e-9);
        assertEquals(50, location.accuracyM);
    }

    @Test
    public void noLocationAtAllIsNull() throws Exception {
        assertNull(SamsungFindApi.parseLocation("{\"operation\":[]}"));
        assertNull(SamsungFindApi.parseLocation("{}"));
        assertNull(SamsungFindApi.parseLocation("{\"operation\":[{\"oprnType\":\"LOCATION\","
                + "\"latitude\":\"1\",\"longitude\":\"2\"}]}"));
    }

    @Test
    public void datesAreUtcAndBadOnesAreZero() {
        assertEquals(1_798_200_000_000L, SamsungFindApi.parseDate("20261225120000"));
        assertEquals(0, SamsungFindApi.parseDate("2026-12-25"));
        assertEquals(0, SamsungFindApi.parseDate(null));
    }

    @Test
    public void batteryWordsBecomePercentages() {
        assertEquals(100, SamsungFindApi.batteryPercent("FULL"));
        assertEquals(5, SamsungFindApi.batteryPercent("VERY_LOW"));
        assertEquals(73, SamsungFindApi.batteryPercent("73"));
        assertEquals(-1, SamsungFindApi.batteryPercent("??"));
    }
}
