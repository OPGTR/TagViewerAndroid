package dev.wander.android.opentagviewer;

import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import dev.wander.android.opentagviewer.ble.BlePermissions;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerPhase;
import dev.wander.android.opentagviewer.ble.BleSoundTriggerStatus;
import dev.wander.android.opentagviewer.ble.ConnectedRssi;
import dev.wander.android.opentagviewer.ble.NearbyTagSighting;
import dev.wander.android.opentagviewer.ble.NearbyTagWatcher;
import dev.wander.android.opentagviewer.ble.ProximityMeter;
import dev.wander.android.opentagviewer.ble.SmartTagScanner;
import dev.wander.android.opentagviewer.ble.StepDetector;
import dev.wander.android.opentagviewer.ble.TagLocator;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.source.ExternalAccessory;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.ui.find.FindNearbyView;
import dev.wander.android.opentagviewer.ui.find.FindReferenceStore;
import dev.wander.android.opentagviewer.ui.find.FindTexts;
import dev.wander.android.opentagviewer.ui.find.Heading;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * "Find": the item's distance and direction, from its Bluetooth signal, for an AirTag (or any Find
 * My tag) and for a Samsung SmartTag.
 *
 * <p><b>How it knows which way.</b> Not UWB: an AirTag will not range with Android, and a SmartTag
 * only with Samsung's own app. Instead {@link TagLocator} triangulates from where the person
 * walks: their steps ({@link StepDetector}) and the gyroscope's heading give their path, and the
 * signal heard at each point of it gives the tag's position. The arrow appears once the readings
 * agree on a direction, faint while they only roughly do.
 *
 * <p><b>Where the readings come from.</b> Advertisements, about every two seconds; and, when the tag
 * accepts a connection, the link's strength four times a second ({@link ConnectedRssi}), which is
 * what makes the search quick. The screen says which.
 *
 * <p>The gyroscope's own rotation vector, without the magnetometer, is used for the heading: indoors
 * the magnetometer is pulled about by steel and wiring, while the gyroscope's slow drift is a few
 * degrees over a search. The arrow only needs the two to agree with each other, not with north.
 */
public class FindNearbyActivity extends AppCompatActivity {
    private static final String TAG = FindNearbyActivity.class.getSimpleName();

    public static final String EXTRA_BEACON_ID = "beaconId";

    /** No reading for this long and the reading is withdrawn rather than left stale. */
    static final long SILENCE_MS = 10_000L;
    /** Assumed stride. The locator allows for it being a tenth or so off. */
    static final double STEP_M = 0.65;
    /** A heading older than this is not paired with a reading. */
    static final long HEADING_STALE_MS = 1_000L;
    /** How often a lost or refused connection is tried again, at most. */
    static final long RECONNECT_AFTER_MS = 15_000L;

    private final ProximityMeter meter = new ProximityMeter();
    private final StepDetector stepDetector = new StepDetector();
    private final float[] rotation = new float[9];
    private final CompositeDisposable lifetime = new CompositeDisposable();

    private TagLocator locator;
    private FindReferenceStore references;

    private String beaconId;
    @Nullable private String accessoryJson;
    private boolean samsung;
    private BeaconRepository beaconRepo;
    private AccessorySightingPersister sightingPersister;

    @Nullable private Disposable watch;
    @Nullable private Disposable connection;
    @Nullable private Disposable silenceCheck;
    @Nullable private Disposable ringing;
    @Nullable private String connectAddress;
    private long connectionEndedAtMs = 0L;
    private long noConnectUntilMs = 0L;
    private long lastHeardMs = 0L;
    private int lastLevel = -1;
    private boolean facing = false;

    @Nullable private SensorManager sensors;
    @Nullable private Sensor rotationSensor;
    @Nullable private Sensor accelerometer;
    private double heading = Double.NaN;
    private long headingAtMs = 0L;

    private TextView levelView;
    private TextView trendView;
    private TextView directionText;
    private TextView directionWords;
    private TextView fastSignal;
    private Button ring;
    private FindNearbyView nearby;
    private View root;

    private final SensorEventListener motion = new SensorEventListener() {
        @Override
        public void onSensorChanged(final SensorEvent event) {
            if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                if (FindNearbyActivity.this.stepDetector.add(event.values[0], event.values[1],
                        event.values[2], System.currentTimeMillis())) {
                    FindNearbyActivity.this.onStep();
                }
                return;
            }
            SensorManager.getRotationMatrixFromVector(FindNearbyActivity.this.rotation, event.values);
            FindNearbyActivity.this.onHeading(Heading.degreesFrom(FindNearbyActivity.this.rotation));
        }

        @Override
        public void onAccuracyChanged(final Sensor sensor, final int accuracy) {
            // Nothing to show; the rotation vector recalibrates itself.
        }
    };

    private final ActivityResultLauncher<String[]> askForBluetooth = this.registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), result -> this.startListening());

    public static Intent forBeacon(final Context context, final String beaconId) {
        return new Intent(context, FindNearbyActivity.class).putExtra(EXTRA_BEACON_ID, beaconId);
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        this.setContentView(R.layout.activity_find_nearby);
        WindowPaddingUtil.insetForSystemBars(this.findViewById(R.id.find_root));
        if (this.getSupportActionBar() != null) {
            this.getSupportActionBar().hide();
        }

        this.beaconId = this.getIntent().getStringExtra(EXTRA_BEACON_ID);
        this.levelView = this.findViewById(R.id.find_level);
        this.trendView = this.findViewById(R.id.find_trend);
        this.nearby = this.findViewById(R.id.find_nearby);
        this.directionText = this.findViewById(R.id.find_direction);
        this.directionWords = this.findViewById(R.id.find_direction_words);
        this.fastSignal = this.findViewById(R.id.find_fast_signal);
        this.ring = this.findViewById(R.id.find_ring);
        this.root = this.findViewById(R.id.find_root);
        this.findViewById(R.id.find_back).setOnClickListener(v -> this.finish());
        this.ring.setOnClickListener(v -> this.ringIt());

        this.sensors = this.getSystemService(SensorManager.class);
        if (this.sensors != null) {
            this.rotationSensor = this.sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            if (this.rotationSensor == null) {
                this.rotationSensor = this.sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            }
            this.accelerometer = this.sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }

        this.references = new FindReferenceStore(this);
        this.beaconRepo = new BeaconRepository(OpenTagViewerDatabase.getInstance(this.getApplicationContext()));
        this.sightingPersister = new AccessorySightingPersister(this.beaconRepo);

        if (this.beaconId == null) {
            this.finish();
            return;
        }
        this.locator = new TagLocator(new Random(), this.references.referenceFor(this.beaconId));
        this.showSearching();

        this.lifetime.add(this.beaconRepo.getById(this.beaconId)
                .map(data -> {
                    this.accessoryJson = data.getOwnedBeaconInfo().accessoryJson;
                    final var parsed = BeaconDataParser.parse(List.of(data));
                    return parsed.isEmpty() ? this.beaconId : parsed.get(0).getName();
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(name -> {
                    ((TextView) this.findViewById(R.id.find_title)).setText(name);
                    this.samsung = ExternalAccessory.isSamsung(this.accessoryJson);
                    this.startListening();
                }, error -> {
                    Log.w(TAG, "Could not load beaconId=" + this.beaconId, error);
                    this.finish();
                }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (this.sensors != null) {
            if (this.rotationSensor != null) {
                this.sensors.registerListener(this.motion, this.rotationSensor, SensorManager.SENSOR_DELAY_GAME);
            }
            if (this.accelerometer != null) {
                this.sensors.registerListener(this.motion, this.accelerometer, SensorManager.SENSOR_DELAY_GAME);
            }
        }
        if (this.accessoryJson != null) {
            this.startListening();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (this.sensors != null) {
            this.sensors.unregisterListener(this.motion);
        }
        this.stopListening();
        this.rememberReference();
    }

    @Override
    protected void onDestroy() {
        this.stopListening();
        if (this.ringing != null) {
            this.ringing.dispose();
        }
        this.lifetime.dispose();
        super.onDestroy();
    }

    /** What this tag measured at one metre, for next time, once this search has learnt it. */
    private void rememberReference() {
        if (this.locator == null || this.beaconId == null) {
            return;
        }
        final TagLocator.Estimate e = this.locator.estimate();
        if (e.readings >= 15 && e.distanceKnown && !Double.isNaN(e.referenceDbm)) {
            this.references.remember(this.beaconId, e.referenceDbm);
        }
    }

    // ---- listening ----

    private void startListening() {
        this.stopListening();

        if (!BlePermissions.granted(this)) {
            this.levelView.setText(R.string.find_needs_bluetooth);
            this.levelView.setTextSize(18);
            this.trendView.setText("");
            this.askForBluetooth.launch(BlePermissions.required());
            return;
        }
        if (this.accessoryJson == null || this.accessoryJson.isEmpty()) {
            this.showNoSignal();
            return;
        }

        if (this.samsung) {
            this.startSamsung();
        } else {
            this.watch = new NearbyTagWatcher(
                    AppDependencies.accessoryMacResolver(), this::onSighting,
                    ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .watch(this.getApplicationContext(), Map.of(this.beaconId, this.accessoryJson))
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(sighting -> this.onReading(sighting.getRssi(), 1.0),
                            error -> Log.w(TAG, "Find watch ended for beaconId=" + this.beaconId, error));
        }

        this.silenceCheck = Observable.interval(1, TimeUnit.SECONDS, AndroidSchedulers.mainThread())
                .subscribe(tick -> {
                    final long since = System.currentTimeMillis() - this.lastHeardMs;
                    if (this.lastHeardMs == 0L && tick >= SILENCE_MS / 1000) {
                        this.showNoSignal();
                    } else if (this.lastHeardMs != 0L && since > SILENCE_MS) {
                        this.meter.reset();
                        this.lastHeardMs = 0L;
                        this.lastLevel = -1;
                        this.showNoSignal();
                    }
                    this.maybeConnect();
                });
    }

    private void stopListening() {
        if (this.watch != null) {
            this.watch.dispose();
            this.watch = null;
        }
        this.endConnection();
        if (this.silenceCheck != null) {
            this.silenceCheck.dispose();
            this.silenceCheck = null;
        }
    }

    /** An AirTag's advertisement: remember its address, to try reading it over a connection. */
    private void onSighting(final NearbyTagSighting sighting, final String mac) {
        this.sightingPersister.onSighting(sighting, mac);
        this.runOnUiThread(() -> this.connectAddress = mac);
    }

    /**
     * A SmartTag connected to this phone already (by SmartThings) is read over that link; one
     * that is not is found by its advertisements, asking which when there are several.
     */
    private void startSamsung() {
        this.levelView.setTextSize(22);
        this.levelView.setText(R.string.find_samsung_searching);
        final List<SmartTagScanner.Candidate> connected = SmartTagScanner.connected(this);
        if (connected.size() == 1) {
            this.useSmartTag(connected.get(0).address);
            return;
        }
        if (connected.size() > 1) {
            this.chooseSmartTag(connected);
            return;
        }
        // Listen for a few seconds and see who is there.
        final Map<String, Integer> heard = new LinkedHashMap<>();
        this.watch = SmartTagScanner.advertisements(this, null)
                .take(6, TimeUnit.SECONDS)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(h -> heard.merge(h.address, h.rssi, Math::max),
                        error -> Log.w(TAG, "SmartTag scan failed", error),
                        () -> {
                            final List<SmartTagScanner.Candidate> candidates = new ArrayList<>();
                            for (final Map.Entry<String, Integer> e : heard.entrySet()) {
                                candidates.add(new SmartTagScanner.Candidate(e.getKey(), null, e.getValue(), false));
                            }
                            if (candidates.isEmpty()) {
                                this.levelView.setTextSize(18);
                                this.levelView.setText(R.string.find_samsung_none);
                            } else if (candidates.size() == 1) {
                                this.useSmartTag(candidates.get(0).address);
                            } else {
                                this.chooseSmartTag(candidates);
                            }
                        });
    }

    private void chooseSmartTag(final List<SmartTagScanner.Candidate> candidates) {
        candidates.sort((a, b) -> Integer.compare(b.rssi, a.rssi));
        final String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            final SmartTagScanner.Candidate c = candidates.get(i);
            final String name = c.name != null ? c.name : "SmartTag";
            labels[i] = c.connected ? name : name + " · " + this.getString(signalWord(c.rssi));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.find_samsung_choose)
                .setItems(labels, (d, which) -> this.useSmartTag(candidates.get(which).address))
                .setNegativeButton(android.R.string.cancel, (d, w) -> this.finish())
                .setCancelable(false)
                .show();
    }

    public static int signalWord(final int rssi) {
        if (rssi >= -65) {
            return R.string.find_signal_strong;
        }
        return rssi >= -80 ? R.string.find_signal_medium : R.string.find_signal_weak;
    }

    private void useSmartTag(final String address) {
        this.connectAddress = address;
        if (this.watch != null) {
            this.watch.dispose();
        }
        this.watch = SmartTagScanner.advertisements(this, address)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(h -> this.onReading(h.rssi, 1.0),
                        error -> Log.w(TAG, "SmartTag watch ended", error));
        this.showSearching();
        this.maybeConnect();
    }

    /** Reads over a connection when there is an address to try and nothing stops it. */
    private void maybeConnect() {
        final long now = System.currentTimeMillis();
        final boolean recentlyEnded = this.connectionEndedAtMs != 0L
                && now - this.connectionEndedAtMs < RECONNECT_AFTER_MS;
        if (this.connection != null || this.connectAddress == null || now < this.noConnectUntilMs
                || recentlyEnded) {
            return;
        }
        this.connection = ConnectedRssi.poll(this.getApplicationContext(), this.connectAddress)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(rssi -> {
                    this.setConnected(true);
                    this.onReading(rssi, TagLocator.CONNECTED_WEIGHT);
                }, error -> this.connectionEnded(), this::connectionEnded);
    }

    private void connectionEnded() {
        this.connection = null;
        this.connectionEndedAtMs = System.currentTimeMillis();
        this.setConnected(false);
    }

    private void endConnection() {
        if (this.connection != null) {
            this.connection.dispose();
            this.connection = null;
        }
        this.setConnected(false);
    }

    private void setConnected(final boolean connected) {
        this.fastSignal.setVisibility(connected ? View.VISIBLE : View.INVISIBLE);
    }

    // ---- what arrives ----

    private void onReading(final int rssi, final double weight) {
        final long now = System.currentTimeMillis();
        this.lastHeardMs = now;
        this.meter.add(rssi);
        final boolean headingFresh = now - this.headingAtMs <= HEADING_STALE_MS;
        this.locator.observe(headingFresh ? this.heading : Double.NaN, rssi, weight);
        this.showReading();
    }

    private void onStep() {
        if (Double.isNaN(this.heading) || !this.locator.hasReadings()) {
            return;
        }
        this.locator.step(this.heading, STEP_M);
        if (this.lastHeardMs != 0L) {
            this.showReading();
        }
    }

    void onHeading(final double raw) {
        if (Double.isNaN(raw)) {
            return;
        }
        this.heading = Heading.smooth(this.heading, raw, 0.25);
        this.headingAtMs = System.currentTimeMillis();
        this.nearby.setHeading(this.heading);
        this.showFacing();
    }

    // ---- showing ----

    private void showSearching() {
        this.nearby.clear();
        this.showFacing();
        this.directionText.setText(this.rotationSensor == null
                ? R.string.find_direction_no_compass : R.string.find_direction_turn);
        this.levelView.setTextSize(44);
        this.levelView.setText(R.string.find_searching);
        this.trendView.setText("");
    }

    private void showNoSignal() {
        this.nearby.clear();
        this.showFacing();
        this.directionText.setText("");
        this.levelView.setTextSize(18);
        this.levelView.setText(this.samsung ? R.string.find_samsung_none : R.string.find_no_signal);
        this.trendView.setText("");
    }

    private void showReading() {
        final TagLocator.Estimate e = this.locator.estimate();
        final int level = this.meter.level();
        final int metres = FindTexts.metres(e);

        this.levelView.setTextSize(44);
        if (metres == 0) {
            this.levelView.setText(R.string.find_here);
        } else if (metres > 0) {
            this.levelView.setText(this.getString(R.string.find_distance_metres, metres));
        } else {
            this.levelView.setText(labelFor(level));
        }
        this.nearby.setProximity(this.meter.fraction(), true);
        this.nearby.setHere(metres == 0);
        this.nearby.setDirection(e.quality, e.bearingDeg);

        switch (this.meter.trend()) {
            case CLOSER:
                this.trendView.setText(R.string.find_trend_closer);
                break;
            case FURTHER:
                this.trendView.setText(R.string.find_trend_further);
                break;
            default:
                this.trendView.setText("");
        }

        if (this.rotationSensor == null) {
            this.directionText.setText(R.string.find_direction_no_compass);
        } else {
            final int hint = FindTexts.hint(e, this.locator.walkedMetres());
            if (hint == R.string.find_direction_progress) {
                this.directionText.setText(this.getString(hint, e.confidencePercent));
            } else {
                this.directionText.setText(hint);
            }
        }

        if (this.lastLevel >= 0 && level > this.lastLevel) {
            this.vibrate(30L + 25L * level);
        }
        this.lastLevel = level;
        this.showFacing();
    }

    /**
     * The words under the distance, and the screen's colour: green while the person faces the
     * arrow, as Apple's does, with a light tap each time they come round to it.
     */
    private void showFacing() {
        final int words = FindTexts.directionWords(this.nearby.getRelativeBearing());
        this.directionWords.setText(words == 0 ? "" : this.getString(words));
        final boolean nowFacing = this.nearby.isFacing();
        this.root.setBackgroundColor(nowFacing ? FindNearbyView.FACING_GREEN : Color.BLACK);
        if (nowFacing && !this.facing) {
            this.vibrate(20L);
        }
        this.facing = nowFacing;
    }

    // ---- sound ----

    /**
     * Plays the item's sound: SmartThings Find for a Samsung device, Bluetooth for a Find My tag.
     * The connection used for reading is let go first, and for a while after: a tag connected to
     * this screen may not advertise, and the sound needs to find it.
     */
    private void ringIt() {
        if (this.accessoryJson == null) {
            return;
        }
        this.endConnection();
        this.noConnectUntilMs = System.currentTimeMillis() + 30_000L;
        if (this.ringing != null) {
            this.ringing.dispose();
        }
        this.ring.setEnabled(false);
        Toast.makeText(this, R.string.find_ring_sent, Toast.LENGTH_SHORT).show();
        this.ringing = AppDependencies.accessorySoundTrigger()
                .playSound(this.getApplicationContext(), this.accessoryJson)
                .filter(update -> update.getPhase() == BleSoundTriggerPhase.DONE)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(update -> {
                    this.ring.setEnabled(true);
                    if (update.getResult().getStatus() != BleSoundTriggerStatus.SUCCESS) {
                        final String why = update.getResult().getMessage();
                        Toast.makeText(this, this.getString(R.string.find_ring_failed,
                                why == null ? update.getResult().getStatus().name() : why),
                                Toast.LENGTH_LONG).show();
                    }
                }, error -> {
                    this.ring.setEnabled(true);
                    Toast.makeText(this, this.getString(R.string.find_ring_failed, error.getMessage()),
                            Toast.LENGTH_LONG).show();
                }, () -> this.ring.setEnabled(true));
    }

    private void vibrate(final long ms) {
        final Vibrator vibrator = this.getSystemService(Vibrator.class);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            vibrator.vibrate(ms);
        }
    }

    static int labelFor(final int level) {
        switch (level) {
            case 0: return R.string.find_level_0;
            case 1: return R.string.find_level_1;
            case 2: return R.string.find_level_2;
            case 3: return R.string.find_level_3;
            default: return R.string.find_level_4;
        }
    }
}
