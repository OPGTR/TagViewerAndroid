package dev.wander.android.opentagviewer;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.wander.android.opentagviewer.battery.BatteryReading;
import dev.wander.android.opentagviewer.battery.KnownBattery;
import dev.wander.android.opentagviewer.ble.FindMyAdvertisement.BatteryLevel;
import dev.wander.android.opentagviewer.found.NewReportFeed;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantClient;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantPublisher;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantSettings;

/**
 * A report written by the app takes the tag's battery to Home Assistant with it, through the
 * publisher the app itself starts, to a stand-in for Home Assistant on this device.
 */
@RunWith(AndroidJUnit4.class)
public class ABatteryReachesHomeAssistantTest {
    private static final String TAG_ID = "a-battery-reaches-home-assistant";

    private final List<String> received = new CopyOnWriteArrayList<>();
    private Context target;
    private ServerSocket homeAssistant;

    @Before
    public void linkToAStandIn() throws IOException {
        this.target = getInstrumentation().getTargetContext();
        this.homeAssistant = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"));
        final Thread thread = new Thread(this::answerOkToEverything, "stand-in Home Assistant");
        thread.setDaemon(true);
        thread.start();

        final HomeAssistantSettings settings = new HomeAssistantSettings(this.target);
        settings.link("http://127.0.0.1:" + this.homeAssistant.getLocalPort(), "token");
        settings.storeRegistration(TAG_ID, new HomeAssistantClient.Registration("W1", null, null));
        HomeAssistantPublisher.start(this.target);
    }

    @After
    public void unlink() throws IOException {
        new HomeAssistantSettings(this.target).unlink();
        new KnownBattery(this.target).forget(TAG_ID);
        this.homeAssistant.close();
    }

    @Test
    public void theBatteryGoesWithTheLocationAndThenOnlyWhenItChanges() throws Exception {
        final long now = System.currentTimeMillis();
        this.battery(BatteryLevel.MEDIUM, null, now - 3_000);
        this.report(now - 3_000);
        Eventually.check(() -> assertEquals(4, this.received.size()));
        assertEquals("update_location", this.received(0).getString("type"));
        assertEquals("last_seen", this.sensor(1).getString("unique_id"));
        assertEquals("battery_state", this.sensor(2).getString("unique_id"));
        assertEquals(this.target.getString(R.string.battery_short_medium),
                this.sensor(2).getString("state"));
        assertEquals("battery_low", this.sensor(3).getString("unique_id"));
        assertEquals(false, this.sensor(3).getBoolean("state"));

        // The same report again with the battery gone low: no location, only the battery.
        this.battery(BatteryLevel.LOW, null, now - 2_000);
        this.report(now - 3_000);
        Eventually.check(() -> assertEquals(6, this.received.size()));
        assertEquals("battery_state", this.sensor(4).getString("unique_id"));
        assertEquals(true, this.sensor(5).getBoolean("state"));

        // Measured now: a percentage, and the level in words is cleared rather than left behind.
        this.battery(BatteryLevel.LOW, 15, now - 1_000);
        this.report(now - 3_000);
        Eventually.check(() -> assertEquals(9, this.received.size()));
        assertEquals(15, this.sensor(6).getInt("state"));
        assertEquals("%", this.sensor(6).getString("unit_of_measurement"));
        assertTrue(this.sensor(7).isNull("state"));
    }

    private void battery(final BatteryLevel level, final Integer percent, final long atMs) {
        new KnownBattery(this.target).put(TAG_ID,
                new BatteryReading(level, percent, atMs, BatteryReading.Source.BLUETOOTH));
    }

    private void report(final long atMs) {
        NewReportFeed.publish(new NewReportFeed.Report(TAG_ID, atMs, 48.85, 2.35, true, 10));
    }

    private JSONObject received(final int index) throws JSONException {
        return new JSONObject(this.received.get(index));
    }

    private JSONObject sensor(final int index) throws JSONException {
        assertEquals("register_sensor", this.received(index).getString("type"));
        return this.received(index).getJSONObject("data");
    }

    /** One request per connection, its body kept, "200 {}" back. */
    private void answerOkToEverything() {
        while (!this.homeAssistant.isClosed()) {
            try (Socket client = this.homeAssistant.accept()) {
                final BufferedReader in = new BufferedReader(
                        new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                int length = 0;
                for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                    if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                        length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    }
                }
                final char[] body = new char[length];
                int read = 0;
                while (read < length) {
                    final int n = in.read(body, read, length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
                client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                        + "Content-Length: 2\r\nConnection: close\r\n\r\n{}").getBytes(StandardCharsets.UTF_8));
                client.getOutputStream().flush();
                this.received.add(new String(new String(body).getBytes(StandardCharsets.ISO_8859_1),
                        StandardCharsets.UTF_8));
            } catch (final IOException e) {
                if (this.homeAssistant.isClosed()) {
                    return;
                }
            }
        }
    }
}
