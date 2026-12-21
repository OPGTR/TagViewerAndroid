package dev.wander.android.opentagviewer;


import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import dev.wander.android.opentagviewer.ble.BlePermissions;
import dev.wander.android.opentagviewer.ble.NearbyTagSighting;
import dev.wander.android.opentagviewer.ble.NearbyTagWatcher;
import dev.wander.android.opentagviewer.ble.ProximityMeter;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.ui.find.ProximityCircleView;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * "Find": a full-screen hot/cold gauge for one tag, from its Bluetooth signal strength.
 *
 * <p><b>Why no arrow, unlike Apple's.</b> Apple's Find Nearby points with UWB, through a session
 * keyed with the owner's keys over a protocol nobody has published (issue #253 upstream). Android
 * has UWB hardware and an API for it, but nothing to talk to the tag with. Bluetooth signal
 * strength is what is left, and it gives proximity, not direction - so this screen says "warmer",
 * which is true, rather than drawing an arrow, which would not be.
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

    private final ProximityMeter meter = new ProximityMeter();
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
    private ProximityCircleView circle;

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
        this.circle = this.findViewById(R.id.find_circle);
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
        if (this.accessoryJson != null) {
            this.startListening();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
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
                        this.lastHeardMs = 0L;
                        this.lastLevel = -1;
                        this.showNoSignal();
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
        this.showReading();
    }

    private void showSearching() {
        this.levelView.setTextSize(40);
        this.levelView.setText(R.string.find_searching);
        this.trendView.setText("");
        this.circle.setFraction(0f);
    }

    private void showNoSignal() {
        this.levelView.setTextSize(18);
        this.levelView.setText(R.string.find_no_signal);
        this.trendView.setText("");
        this.circle.setFraction(0f);
    }

    private void showReading() {
        final int level = this.meter.level();
        this.levelView.setTextSize(40);
        this.levelView.setText(labelFor(level));
        this.circle.setFraction(this.meter.fraction());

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
        final Vibrator vibrator = this.getSystemService(Vibrator.class);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        final long ms = 30L + 25L * level;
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
