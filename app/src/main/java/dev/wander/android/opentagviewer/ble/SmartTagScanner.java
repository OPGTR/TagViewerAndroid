package dev.wander.android.opentagviewer.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.reactivex.rxjava3.core.Observable;

/**
 * Finds a Samsung SmartTag nearby over Bluetooth, for the Find screen.
 *
 * <p><b>What can and cannot be known.</b> A SmartTag's advertisements carry a privacy id that
 * changes every fifteen minutes and is derived from keys only Samsung's servers and the owner's
 * phone hold, so this app cannot tell one SmartTag's advertisement from another's. What it can do:
 *
 * <ol>
 *   <li><b>Near the owner's Galaxy phone, a SmartTag stays connected to it</b> through SmartThings.
 *   That connection is listed system-wide, with the tag's Bluetooth name, and another app may
 *   read its signal strength through the same link ({@link ConnectedRssi}). On the owner's own
 *   phone - which is when somebody is searching their home - this is the usual case.</li>
 *   <li>Otherwise, it listens for Samsung's offline-finding advertisements (service data
 *   {@code 0xFD5A}) and offers whatever it hears. With one SmartTag in range that is the one; with
 *   several, the person chooses, by signal strength.</li>
 * </ol>
 */
public final class SmartTagScanner {
    private static final String TAG = SmartTagScanner.class.getSimpleName();

    public static final ParcelUuid SAMSUNG_FIND_UUID =
            ParcelUuid.fromString("0000fd5a-0000-1000-8000-00805f9b34fb");

    public static final class Candidate {
        public final String address;
        @Nullable public final String name;
        public final int rssi;
        public final boolean connected;

        public Candidate(final String address, @Nullable final String name, final int rssi, final boolean connected) {
            this.address = address;
            this.name = name;
            this.rssi = rssi;
            this.connected = connected;
        }
    }

    /** One advertisement heard: who, and how strong. */
    public static final class Heard {
        public final String address;
        public final int rssi;

        Heard(final String address, final int rssi) {
            this.address = address;
            this.rssi = rssi;
        }
    }

    private SmartTagScanner() {
    }

    /** Whether a Bluetooth name is a SmartTag's. Samsung has used all of these. */
    public static boolean isSmartTagName(@Nullable final String name) {
        if (name == null) {
            return false;
        }
        final String n = name.toLowerCase(Locale.ROOT).replace(" ", "");
        return n.contains("smarttag") || n.contains("galaxytag");
    }

    /** SmartTags connected to this phone right now, by any app. */
    @SuppressLint("MissingPermission") // callers check BlePermissions.granted
    public static List<Candidate> connected(final Context context) {
        final List<Candidate> found = new ArrayList<>();
        final BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) {
            return found;
        }
        try {
            for (final BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                final String name = device.getName();
                if (isSmartTagName(name)) {
                    found.add(new Candidate(device.getAddress(), name, 0, true));
                }
            }
        } catch (final RuntimeException e) {
            Log.w(TAG, "Could not list connected devices", e);
        }
        return found;
    }

    /**
     * Samsung offline-finding advertisements, as they arrive; only {@code onlyAddress}'s when one
     * is given. Completes, rather than erroring, when Bluetooth is off or the scan fails.
     */
    @SuppressLint("MissingPermission")
    public static Observable<Heard> advertisements(final Context context, @Nullable final String onlyAddress) {
        return Observable.create(emitter -> {
            final BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            final BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            final BluetoothLeScanner scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                emitter.onComplete();
                return;
            }
            final ScanCallback callback = new ScanCallback() {
                @Override
                public void onScanResult(final int callbackType, final ScanResult result) {
                    final String address = result.getDevice().getAddress();
                    if (onlyAddress != null && !onlyAddress.equalsIgnoreCase(address)) {
                        return;
                    }
                    if (!emitter.isDisposed()) {
                        emitter.onNext(new Heard(address, result.getRssi()));
                    }
                }

                @Override
                public void onScanFailed(final int errorCode) {
                    Log.w(TAG, "SmartTag scan failed (errorCode=" + errorCode + ")");
                    if (!emitter.isDisposed()) {
                        emitter.onComplete();
                    }
                }
            };
            final List<ScanFilter> filters = new ArrayList<>();
            filters.add(new ScanFilter.Builder().setServiceData(SAMSUNG_FIND_UUID, new byte[0], new byte[0]).build());
            filters.add(new ScanFilter.Builder().setServiceUuid(SAMSUNG_FIND_UUID).build());
            scanner.startScan(filters, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build(), callback);
            emitter.setCancellable(() -> {
                try {
                    scanner.stopScan(callback);
                } catch (final RuntimeException e) {
                    // Bluetooth turned off meanwhile: nothing left to stop.
                }
            });
        });
    }
}
