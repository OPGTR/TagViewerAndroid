package dev.wander.android.opentagviewer;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

import dev.wander.android.opentagviewer.samsung.SamsungAuth;
import dev.wander.android.opentagviewer.samsung.SamsungSession;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.ui.importing.ExternalDeviceImporter;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Settings -> Samsung SmartThings Find: sign in to the Samsung account in a browser of the person's
 * choosing, then add the account's SmartTags to the map.
 *
 * <p><b>Why a browser, not a page inside the app.</b> A Samsung account made with Google can only be
 * entered through Google, and Google refuses sign-ins inside an app's embedded page. In a browser it
 * is allowed, so the person signs in there - with Google, a password or a passkey - and Samsung sends
 * the browser back to an address only this screen answers ({@link SamsungAuth#REDIRECT_URI},
 * declared in the manifest). See {@link SamsungAuth} for the rest, and whose sign-in it borrows.
 *
 * <p>The sign-in renews itself after that: there is nothing to do again unless Samsung ends it.
 */
public class SamsungFindActivity extends AppCompatActivity {
    private static final String TAG = SamsungFindActivity.class.getSimpleName();

    public static final String EXTRA_IMPORT_AFTER_SIGN_IN = "importAfterSignIn";

    private final CompositeDisposable lifetime = new CompositeDisposable();
    private ExtraSourcesSettings settings;
    private SamsungSession session;
    private ExternalDeviceImporter importer;

    private TextView status;
    /** Why a SmartTag's location could not be had last time - see SamsungSession.lastProblem. */
    private TextView problem;
    private Button connect;
    private Button importDevices;
    private Button disconnect;

    public static Intent toSignInAndImport(final Context context) {
        return new Intent(context, SamsungFindActivity.class).putExtra(EXTRA_IMPORT_AFTER_SIGN_IN, true);
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        this.setContentView(R.layout.activity_samsung_find);
        WindowPaddingUtil.insetForSystemBarsAndKeyboard(this.findViewById(R.id.samsung_find_root));
        if (this.getSupportActionBar() != null) {
            this.getSupportActionBar().hide();
        }
        this.settings = new ExtraSourcesSettings(this);
        this.session = new SamsungSession(this.settings);
        this.importer = new ExternalDeviceImporter(this, this::showState);

        ((TextView) this.findViewById(R.id.samsung_find_explainer)).setText(R.string.samsung_find_explainer);
        this.status = this.findViewById(R.id.samsung_find_status);
        this.problem = this.findViewById(R.id.samsung_find_problem);
        this.connect = this.findViewById(R.id.samsung_find_connect);
        this.importDevices = this.findViewById(R.id.samsung_find_import);
        this.disconnect = this.findViewById(R.id.samsung_find_disconnect);

        this.findViewById(R.id.samsung_find_back).setOnClickListener(v -> this.finish());
        this.connect.setOnClickListener(v -> this.openSignInInABrowser());
        this.importDevices.setOnClickListener(v -> this.importer.importFromSamsung());
        this.disconnect.setOnClickListener(v -> {
            this.session.signOut();
            this.showState();
        });

        this.showState();
        if (!this.handleReturn(this.getIntent())
                && this.getIntent().getBooleanExtra(EXTRA_IMPORT_AFTER_SIGN_IN, false)
                && (!this.session.isSignedIn() || this.session.isExpired())) {
            this.status.setText(R.string.samsung_find_sign_in_first);
        }
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        super.onNewIntent(intent);
        this.setIntent(intent);
        this.handleReturn(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The map asks for locations meanwhile; what it last ran into is worth showing fresh
        this.showState();
    }

    @Override
    protected void onDestroy() {
        this.lifetime.dispose();
        super.onDestroy();
    }

    void showState() {
        final boolean signedIn = this.session.isSignedIn();
        final boolean expired = signedIn && this.session.isExpired();
        this.importDevices.setVisibility(signedIn && !expired ? View.VISIBLE : View.GONE);
        this.disconnect.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        this.connect.setVisibility(!signedIn || expired ? View.VISIBLE : View.GONE);
        this.connect.setText(expired ? R.string.samsung_find_reconnect : R.string.samsung_find_connect);
        this.status.setText(!signedIn ? R.string.samsung_find_not_signed_in
                : expired ? R.string.samsung_find_expired : R.string.samsung_find_signed_in);
        final String problem = signedIn && !expired ? this.session.lastProblem() : "";
        this.problem.setVisibility(problem.isEmpty() ? View.GONE : View.VISIBLE);
        this.problem.setText(SamsungSession.NO_LOCATION.equals(problem)
                ? this.getString(R.string.samsung_find_no_location)
                : this.getString(R.string.samsung_find_problem, problem));
    }

    /**
     * Builds Samsung's sign-in address (it asks Samsung for its key first) and offers every browser
     * on the phone to open it in, rather than picking one: whichever the person is signed in to
     * Google in is the one that saves them typing anything.
     */
    private void openSignInInABrowser() {
        this.connect.setEnabled(false);
        this.status.setText(R.string.samsung_find_preparing);
        final SamsungAuth.Pending pending = this.session.begin();
        final SamsungAuth.Device device = new SamsungAuth.Device(Build.MODEL,
                Build.MANUFACTURER + " " + Build.MODEL, String.valueOf(Build.VERSION.SDK_INT),
                countryCode());
        this.lifetime.add(Single.fromCallable(() -> new SamsungAuth().signInUrl(pending, device))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(url -> {
                    this.connect.setEnabled(true);
                    this.status.setText(R.string.samsung_find_finish_in_browser);
                    final Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addCategory(Intent.CATEGORY_BROWSABLE);
                    try {
                        this.startActivity(Intent.createChooser(view, this.getString(R.string.samsung_find_choose_browser)));
                    } catch (final ActivityNotFoundException e) {
                        Toast.makeText(this, R.string.samsung_find_no_browser, Toast.LENGTH_LONG).show();
                        this.showState();
                    }
                }, error -> {
                    Log.w(TAG, "Could not prepare the Samsung sign-in", error);
                    this.connect.setEnabled(true);
                    this.showState();
                    Toast.makeText(this, this.getString(R.string.samsung_find_sign_in_failed, error.getMessage()),
                            Toast.LENGTH_LONG).show();
                }));
    }

    /** Samsung sending the browser back here. True if the intent was such a return. */
    private boolean handleReturn(@Nullable final Intent intent) {
        final Uri data = intent == null ? null : intent.getData();
        if (data == null || !SamsungAuth.REDIRECT_SCHEME.equalsIgnoreCase(data.getScheme())) {
            return false;
        }
        // Handled once: a recreated screen must not redeem the same code again.
        intent.setData(null);
        final SamsungAuth.Pending pending = this.session.pending();
        if (pending == null) {
            Toast.makeText(this, R.string.samsung_find_sign_in_stale, Toast.LENGTH_LONG).show();
            return true;
        }
        final String url = data.toString();
        this.status.setText(R.string.samsung_find_finishing);
        this.connect.setEnabled(false);
        this.lifetime.add(Single.fromCallable(() -> new SamsungAuth().finish(pending,
                        SamsungAuth.Return.parse(url, pending.state)))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(tokens -> {
                    this.session.signedIn(tokens);
                    this.connect.setEnabled(true);
                    this.showState();
                    this.importer.importFromSamsung();
                }, error -> {
                    Log.w(TAG, "The Samsung sign-in could not be finished", error);
                    this.connect.setEnabled(true);
                    this.showState();
                    Toast.makeText(this, this.getString(R.string.samsung_find_sign_in_failed, error.getMessage()),
                            Toast.LENGTH_LONG).show();
                }));
        return true;
    }

    private String countryCode() {
        final String country = Locale.getDefault().getCountry();
        return country.isEmpty() ? "us" : country.toLowerCase(Locale.ROOT);
    }
}
