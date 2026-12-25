package dev.wander.android.opentagviewer.db.repo;

import java.util.concurrent.atomic.AtomicLong;

/**
 * A counter that goes up whenever devices are added from a screen other than the map, so the map
 * can tell on resume that what it loaded is out of date.
 *
 * <p>The map loads the device list once, when it is created. Devices added from Settings - the
 * Samsung screen, which the browser sign-in returns to - were stored and listed under My devices,
 * and stayed missing from the map, its Devices and its Items until the app was restarted, because
 * nothing told the map. Process-wide on purpose: the map and the screen that added them are
 * different activities, and a restarted process reloads everything anyway.
 */
public final class DeviceListChanges {
    private static final AtomicLong VERSION = new AtomicLong();

    private DeviceListChanges() {
    }

    public static long current() {
        return VERSION.get();
    }

    public static void changed() {
        VERSION.incrementAndGet();
    }
}
