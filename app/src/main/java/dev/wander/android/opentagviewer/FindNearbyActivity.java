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
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import dev.wander.android.opentagviewer.ble.BearingEstimator;
import dev.wander.android.opentagviewer.ble.BlePermissions;
import dev.wander.android.opentagviewer.ble.NearbyTagSighting;
import dev.wander.android.opentagviewer.ble.NearbyTagWatcher;
import dev.wander.android.opentagviewer.ble.ProximityMeter;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.ui.find.FindNearbyView;
import dev.wander.android.opentagviewer.ui.find.Heading;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * "Find": a full-screen hot/cold gauge for one tag, from its Bluetooth signal strength.
 *
 * <p><b>The arrow is not Apple's.</b> Apple's Find Nearby points with UWB, through a session
 * keyed with the owner's keys over a protocol nobody has published (issue #253 upstream). Android
 * has UWB hardware and an API for it, but nothing to talk to the tag with. Bluetooth signal
 * strength is what is left. On its own it gives proximity, not direction; paired with the compass
 * while the person turns on the spot, their body's shadow gives a rough direction - see
 * {@link BearingEstimator}. So the arrow only appears after a turn, is drawn faint while it is
 * rough, and the screen says that walls and reflections can mislead it, because they can.
 *
 * <p>The listening is the same {@link NearbyTagWatcher} the device screen uses, at the
 * low-latency scan rate, for this one tag. Every sighting also goes through
 * {@link AccessorySightingPersister}, so searching for a tag corrects its key alignment as a side
 * effect, exactly as opening its device screen does.
 */
public class FindNearbyActivity extends AppCompatActivity {
    private static final String TAG = FindNearbyActivity.class.getSimpleName();

    public static final String EXTRA_BEACON_ID = "beaconId";

    /** No advertisement for this long and the reading is withdrawn rather than left stale. */
    static final long SILENCE_MS = 8_000L;

    /** A heading older than this is not paired with a reading - the sensor stalled. */
    static final long HEADING_STALE_MS = 1_000L;

    private final ProximityMeter meter = new ProximityMeter();
    private final BearingEstimator bearings = new BearingEstimator();
    private final float[] rotation = new float[9];
    private final CompositeDisposable lifetime = new CompositeDisposable();

    private String beaconId;
    @Nullable private String accessoryJson;
    private BeaconRepository beaconRepo;
    private AccessorySightingPersister sightingPersister;

    @Nullable private Disposable watch;
    @Nullable private Disposable silenceCheck;
    private long lastHeardMs = 0L;
    private int lastLevel = -1;

    private TextView levelView;
    private TextView trendView;
    private FindNearbyView nearby;
    private TextView directionText;
    private TextView directionWords;
    private View root;

    @Nullable private SensorManager sensors;
    @Nullable private Sensor rotationSensor;
    private double heading = Double.NaN;
    private long headingAtMs = 0L;
    private boolean facing = false;

    private final SensorEventListener compass = new SensorEventListener() {
        @Override
        public void onSensorChanged(final SensorEvent event) {
            SensorManager.getRotationMatrixFromVector(FindNearbyActivity.this.rotation, event.values);
            FindNearbyActivity.this.onHeading(
                    Heading.degreesFrom(FindNearbyActivity.this.rotation));
        }

        @Override
        public void onAccuracyChanged(final Sensor sensor, final int accuracy) {
            // The rotation vector recalibrates itself; nothing to show.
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
        this.root = this.findViewById(R.id.find_root);

        // The fused rotation vector, gyroscope included, rather than the raw magnetometer: turning
        // on the spot is exactly the motion a magnetometer alone lags behind.
        this.sensors = this.getSystemService(SensorManager.class);
        this.rotationSensor = this.sensors == null ? null
                : this.sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        this.findViewById(R.id.find_back).setOnClickListener(v -> this.finish());

        this.beaconRepo = new BeaconRepository(
                OpenTagViewerDatabase.getInstance(this.getApplicationContext()));
        this.sightingPersister = new AccessorySightingPersister(this.beaconRepo);

        this.showSearching();

        if (this.beaconId == null) {
            this.finish();
            return;
        }

        this.lifetime.add(this.beaconRepo.getById(this.beaconId)
                .map(data -> {
                    this.accessoryJson = data.getOwnedBeaconInfo().accessoryJson;
                    final var parsed = BeaconDataParser.parse(List.of(data));
                    return parsed.isEmpty() ? this.beaconId : parsed.get(0).getName();
                })
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(name -> {
                    ((TextView) this.findViewById(R.id.find_title))
                            .setText(this.getString(R.string.find_title, name));
                    this.startListening();
                }, error -> {
                    Log.w(TAG, "Could not load beaconId=" + this.beaconId, error);
                    this.finish();
                }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (this.sensors != null && this.rotationSensor != null) {
            this.sensors.registerListener(this.compass, this.rotationSensor,
                    SensorManager.SENSOR_DELAY_GAME);
        }
        if (this.accessoryJson != null) {
            this.startListening();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (this.sensors != null) {
            this.sensors.unregisterListener(this.compass);
        }
        this.stopListening();
    }

    @Override
    protected void onDestroy() {
        this.stopListening();
        this.lifetime.dispose();
        super.onDestroy();
    }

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

        this.watch = new NearbyTagWatcher(
                AppDependencies.accessoryMacResolver(), this.sightingPersister::onSighting,
                ScanSettings.SCAN_MODE_LOW_LATENCY)
                .watch(this.getApplicationContext(), Map.of(this.beaconId, this.accessoryJson))
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::onHeard,
                        error -> Log.w(TAG, "Find watch ended for beaconId=" + this.beaconId, error));

        this.silenceCheck = Observable.interval(1, TimeUnit.SECONDS, AndroidSchedulers.mainThread())
                .subscribe(tick -> {
                    final long since = System.currentTimeMillis() - this.lastHeardMs;
                    if (this.lastHeardMs == 0L && tick >= SILENCE_MS / 1000) {
                        this.showNoSignal();
                    } else if (this.lastHeardMs != 0L && since > SILENCE_MS) {
                        this.meter.reset();
                        this.bearings.reset();
                        this.lastHeardMs = 0L;
                        this.lastLevel = -1;
                        this.showNoSignal();
                    } else if (this.lastHeardMs != 0L) {
                        // Readings expire with time even when none arrive.
                        this.showDirection();
                    }
                });
    }

    private void stopListening() {
        if (this.watch != null) {
            this.watch.dispose();
            this.watch = null;
        }
        if (this.silenceCheck != null) {
            this.silenceCheck.dispose();
            this.silenceCheck = null;
        }
    }

    private void onHeard(final NearbyTagSighting sighting) {
        this.lastHeardMs = System.currentTimeMillis();
        this.meter.add(sighting.getRssi());
        if (this.lastHeardMs - this.headingAtMs <= HEADING_STALE_MS) {
            this.bearings.add(this.heading, sighting.getRssi(), this.lastHeardMs);
        }
        this.showReading();
        this.showDirection();
    }

    void onHeading(final double raw) {
        if (Double.isNaN(raw)) {
            return;
        }
        this.heading = Heading.smooth(this.heading, raw, 0.2);
        this.headingAtMs = System.currentTimeMillis();
        this.nearby.setHeading(this.heading);
        this.showFacing();
    }

    private void showDirection() {
        if (this.rotationSensor == null) {
            this.directionText.setText(R.string.find_direction_no_compass);
            return;
        }
        final BearingEstimator.Estimate estimate =
                this.bearings.estimate(System.currentTimeMillis());
        this.nearby.setEstimate(estimate);
        final int message = directionMessage(estimate);
        if (message == R.string.find_direction_progress) {
            this.directionText.setText(this.getString(message, turnProgressPercent(estimate)));
        } else {
            this.directionText.setText(message);
        }
        this.showFacing();
    }

    /** How much of the turn a good direction needs is done, 0..100. */
    public static int turnProgressPercent(final BearingEstimator.Estimate estimate) {
        return Math.min(100, estimate.coveredCount() * 100 / BearingEstimator.GOOD_BINS);
    }

    /** "Ahead", "to your right" and so on, for an angle relative to where the person faces. */
    public static int directionWords(final double relativeDeg) {
        if (Double.isNaN(relativeDeg)) {
            return 0;
        }
        final double a = Math.abs(relativeDeg);
        if (a <= FindNearbyView.FACING_DEG) {
            return R.string.find_ahead;
        }
        if (a >= 135) {
            return R.string.find_behind;
        }
        if (a < 60) {
            return relativeDeg > 0 ? R.string.find_slightly_right : R.string.find_slightly_left;
        }
        return relativeDeg > 0 ? R.string.find_to_the_right : R.string.find_to_the_left;
    }

    /** What to tell the person, for an estimate. */
    public static int directionMessage(final BearingEstimator.Estimate estimate) {
        switch (estimate.quality) {
            case GOOD:
                return R.string.find_direction_good;
            case ROUGH:
                return R.string.find_direction_rough;
            default:
                final int covered = estimate.coveredCount();
                if (covered == 0) {
                    return R.string.find_direction_turn;
                }
                // The circle is all but done and still no shadow showed: turning more will not help.
                return covered >= BearingEstimator.BINS - 1
                        ? R.string.find_direction_unclear : R.string.find_direction_progress;
        }
    }

    /**
     * The words under the level, and the screen's colour: green while the person faces the
     * arrow, as Apple's does, with a light tap each time they come round to it.
     */
    private void showFacing() {
        final int words = directionWords(this.nearby.getRelativeBearing());
        this.directionWords.setText(words == 0 ? "" : this.getString(words));
        final boolean nowFacing = this.nearby.isFacing();
        this.root.setBackgroundColor(nowFacing ? FindNearbyView.FACING_GREEN : Color.BLACK);
        if (nowFacing && !this.facing) {
            this.vibrate(20L);
        }
        this.facing = nowFacing;
    }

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
        this.levelView.setText(R.string.find_no_signal);
        this.trendView.setText("");
    }

    private void showReading() {
        final int level = this.meter.level();
        this.levelView.setTextSize(44);
        this.levelView.setText(labelFor(level));
        this.nearby.setProximity(this.meter.fraction(), true);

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

        if (this.lastLevel >= 0 && level > this.lastLevel) {
            this.tick(level);
        }
        this.lastLevel = level;
    }

    /** One short buzz per level gained, stronger the closer it gets. */
    private void tick(final int level) {
        this.vibrate(30L + 25L * level);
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
