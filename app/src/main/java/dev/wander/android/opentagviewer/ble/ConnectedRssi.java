package dev.wander.android.opentagviewer.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

import io.reactivex.rxjava3.core.Observable;

/**
 * Reads a tag's signal strength over a Bluetooth connection, four times a second.
 *
 * <p><b>Why.</b> A tag advertises about every two seconds, so listening alone gives the
 * {@link TagLocator} one reading per three steps. Connected, the phone can ask the radio for the
 * link's strength whenever it likes. That is the difference between finding a tag across a room
 * in about twenty steps and in about forty (see {@code TagLocatorTest}).
 *
 * <p>Nothing is sent to the tag: a connection and {@code readRemoteRssi}, no service discovery and
 * no writes. A SmartTag near its owner's Galaxy phone is usually connected to it already, and a
 * second app's client shares that link, so asking costs the tag nothing at all.
 *
 * <p><b>Not guaranteed, so never required.</b> A tag may refuse the connection, or stop advertising
 * while connected and then drop it; Find falls back to advertisements whenever this ends. The
 * stream completes, rather than erroring, when the link cannot be had or is lost.
 */
public final class ConnectedRssi {
    private static final String TAG = ConnectedRssi.class.getSimpleName();

    static final long POLL_MS = 250L;
    static final long CONNECT_TIMEOUT_MS = 8_000L;

    private ConnectedRssi() {
    }

    @SuppressLint("MissingPermission") // BlePermissions.granted is checked by every caller
    public static Observable<Integer> poll(final Context context, final String address) {
        return Observable.create(emitter -> {
            final BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            final BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled() || !BluetoothAdapter.checkBluetoothAddress(address)) {
                emitter.onComplete();
                return;
            }
            final BluetoothDevice device = adapter.getRemoteDevice(address);
            final Handler handler = new Handler(Looper.getMainLooper());
            final AtomicBoolean connected = new AtomicBoolean(false);
            final AtomicBoolean done = new AtomicBoolean(false);
            final BluetoothGatt[] gattRef = new BluetoothGatt[1];

            final Runnable poller = new Runnable() {
                @Override
                public void run() {
                    if (done.get() || gattRef[0] == null) {
                        return;
                    }
                    gattRef[0].readRemoteRssi();
                    handler.postDelayed(this, POLL_MS);
                }
            };

            final Runnable finish = () -> {
                if (done.compareAndSet(false, true)) {
                    handler.removeCallbacksAndMessages(null);
                    if (gattRef[0] != null) {
                        gattRef[0].disconnect();
                        gattRef[0].close();
                    }
                    if (!emitter.isDisposed()) {
                        emitter.onComplete();
                    }
                }
            };

            final BluetoothGattCallback callback = new BluetoothGattCallback() {
                @Override
                public void onConnectionStateChange(final BluetoothGatt gatt, final int status, final int newState) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        connected.set(true);
                        Log.i(TAG, "Connected to read the signal four times a second");
                        handler.post(poller);
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        Log.i(TAG, "Connection ended (status=" + status + "); back to advertisements");
                        handler.post(finish);
                    }
                }

                @Override
                public void onReadRemoteRssi(final BluetoothGatt gatt, final int rssi, final int status) {
                    if (status == BluetoothGatt.GATT_SUCCESS && rssi < 0 && !emitter.isDisposed()) {
                        emitter.onNext(rssi);
                    }
                }
            };

            gattRef[0] = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
            handler.postDelayed(() -> {
                if (!connected.get()) {
                    Log.i(TAG, "No connection within " + CONNECT_TIMEOUT_MS + " ms; advertisements only");
                    finish.run();
                }
            }, CONNECT_TIMEOUT_MS);
            emitter.setCancellable(() -> handler.post(finish));
        });
    }
}
