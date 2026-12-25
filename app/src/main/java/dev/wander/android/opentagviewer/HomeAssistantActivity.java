package dev.wander.android.opentagviewer;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

import java.security.SecureRandom;
import java.util.Locale;

import dev.wander.android.opentagviewer.homeassistant.HomeAssistantClient;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantPublisher;
import dev.wander.android.opentagviewer.homeassistant.HomeAssistantSettings;
import dev.wander.android.opentagviewer.service.BackgroundRefreshJob;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import android.widget.FrameLayout;

/**
 * Settings -> Home Assistant: type the address, sign in on Home Assistant's own page, done. Every
 * tag then appears in Home Assistant as a device with a tracker, and follows what the app hears.
 * See {@link HomeAssistantClient} for how, and why nothing needs installing on that side.
 */
public class HomeAssistantActivity extends AppCompatActivity {
    private static final String TAG = HomeAssistantActivity.class.getSimpleName();

    private final CompositeDisposable lifetime = new CompositeDisposable();
    private HomeAssistantSettings settings;

    private EditText urlField;
    private TextView status;
    private Button connect;
    private Button sendNow;
    private Button disconnect;
    private MaterialSwitch enabled;
    private View batteryLimit;
    private View loginOverlay;
    private WebView webView;

    private String expectedState;
    private String pendingUrl;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        this.setContentView(R.layout.activity_home_assistant);
        WindowPaddingUtil.insetForSystemBarsAndKeyboard(this.findViewById(R.id.home_assistant_root));
        if (this.getSupportActionBar() != null) {
            this.getSupportActionBar().hide();
        }
        this.settings = new HomeAssistantSettings(this);

        ((TextView) this.findViewById(R.id.home_assistant_explainer)).setText(R.string.home_assistant_explainer);
        this.urlField = this.findViewById(R.id.home_assistant_url);
        this.status = this.findViewById(R.id.home_assistant_status);
        this.connect = this.findViewById(R.id.home_assistant_connect);
        this.sendNow = this.findViewById(R.id.home_assistant_send_now);
        this.disconnect = this.findViewById(R.id.home_assistant_disconnect);
        this.enabled = this.findViewById(R.id.home_assistant_enabled);
        this.loginOverlay = this.findViewById(R.id.home_assistant_login);

        this.findViewById(R.id.home_assistant_back).setOnClickListener(v -> this.finish());
        this.findViewById(R.id.home_assistant_login_cancel).setOnClickListener(v -> this.closeLogin());
        this.connect.setOnClickListener(v -> this.startLogin());
        this.sendNow.setOnClickListener(v -> this.sendEverythingNow());
        this.disconnect.setOnClickListener(v -> {
            this.settings.unlink();
            BackgroundRefreshJob.sync(this);
            this.showState();
        });
        this.enabled.setOnCheckedChangeListener((b, on) -> this.sendAutomatically(on));

        this.getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (HomeAssistantActivity.this.loginOverlay.getVisibility() == View.VISIBLE) {
                    if (HomeAssistantActivity.this.webView != null
                            && HomeAssistantActivity.this.webView.canGoBack()) {
                        HomeAssistantActivity.this.webView.goBack();
                    } else {
                        HomeAssistantActivity.this.closeLogin();
                    }
                } else {
                    HomeAssistantActivity.this.finish();
                }
            }
        });

        this.batteryLimit = this.findViewById(R.id.home_assistant_battery_limit);
        this.findViewById(R.id.home_assistant_battery_limit_lift)
                .setOnClickListener(v -> this.askToLiftTheBatteryLimit());

        this.urlField.setText(this.settings.url());
    }

    /** Here rather than in onCreate: Android's own battery question is answered over this screen. */
    @Override
    protected void onResume() {
        super.onResume();
        this.showState();
    }

    private void sendAutomatically(final boolean on) {
        this.settings.setEnabled(on);
        BackgroundRefreshJob.sync(this);
        this.showState();
    }

    /** Android's own yes-or-no question, and its settings list on a phone that lacks it. */
    @SuppressLint("BatteryLife")
    private void askToLiftTheBatteryLimit() {
        try {
            this.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + this.getPackageName())));
        } catch (final ActivityNotFoundException e) {
            try {
                this.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (final ActivityNotFoundException none) {
                Log.w(TAG, "This phone has no battery optimisation screen", none);
            }
        }
    }

    private boolean isHeldBackToSaveBattery() {
        final PowerManager power = this.getSystemService(PowerManager.class);
        return power != null && !power.isIgnoringBatteryOptimizations(this.getPackageName());
    }

    @Override
    protected void onDestroy() {
        this.lifetime.dispose();
        if (this.webView != null) {
            this.webView.destroy();
        }
        super.onDestroy();
    }

    /** What the screen says and offers, from what is stored. */
    void showState() {
        final boolean linked = this.settings.isLinked();
        this.enabled.setOnCheckedChangeListener(null);
        this.enabled.setChecked(this.settings.isEnabled());
        this.enabled.setOnCheckedChangeListener((b, on) -> this.sendAutomatically(on));
        this.enabled.setVisibility(linked ? View.VISIBLE : View.GONE);
        this.sendNow.setVisibility(linked ? View.VISIBLE : View.GONE);
        this.disconnect.setVisibility(linked ? View.VISIBLE : View.GONE);
        this.batteryLimit.setVisibility(this.settings.isEnabled() && this.isHeldBackToSaveBattery()
                ? View.VISIBLE : View.GONE);
        this.connect.setText(linked ? R.string.home_assistant_reconnect : R.string.home_assistant_connect);

        if (!linked) {
            this.status.setText(R.string.home_assistant_not_linked);
            return;
        }
        final StringBuilder text = new StringBuilder(this.getString(R.string.home_assistant_linked_to,
                this.settings.url(), this.settings.registeredCount()));
        final long lastSent = this.settings.lastSentAt();
        if (lastSent > 0) {
            text.append('\n').append(this.getString(R.string.home_assistant_last_sent,
                    DateUtils.getRelativeTimeSpanString(lastSent, System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS)));
        }
        final long background = this.settings.backgroundAt();
        if (this.settings.isEnabled() && background > 0) {
            text.append('\n').append(this.getString(R.string.home_assistant_background_last,
                    DateUtils.getRelativeTimeSpanString(background, System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS)));
            if (this.settings.backgroundAppleFailed()) {
                text.append('\n').append(this.getString(R.string.home_assistant_background_apple_failed));
            }
        }
        final String error = this.settings.lastError();
        if (error != null) {
            text.append('\n').append(this.getString(R.string.home_assistant_last_error, error));
        }
        this.status.setText(text);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setUpWebView() {
        if (this.webView != null) {
            return;
        }
        this.webView = new WebView(this);
        ((FrameLayout) this.findViewById(R.id.home_assistant_webview_holder)).addView(this.webView,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
        // Home Assistant's sign-in page is a web app; it needs scripts and storage to run at all.
        this.webView.getSettings().setJavaScriptEnabled(true);
        this.webView.getSettings().setDomStorageEnabled(true);
        this.webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(final WebView view, final WebResourceRequest request) {
                return HomeAssistantActivity.this.maybeFinishLogin(request.getUrl().toString());
            }

            @Override
            public void onPageFinished(final WebView view, final String url) {
                HomeAssistantActivity.this.findViewById(R.id.home_assistant_login_progress)
                        .setVisibility(View.INVISIBLE);
            }
        });
    }

    private void startLogin() {
        final String url = HomeAssistantClient.normaliseBaseUrl(this.urlField.getText().toString());
        if (url.isEmpty()) {
            this.urlField.setError(this.getString(R.string.home_assistant_url_missing));
            return;
        }
        this.pendingUrl = url;
        final byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        final StringBuilder state = new StringBuilder();
        for (final byte b : random) {
            state.append(String.format(Locale.ROOT, "%02x", b));
        }
        this.expectedState = state.toString();

        this.setUpWebView();
        this.loginOverlay.setVisibility(View.VISIBLE);
        this.findViewById(R.id.home_assistant_login_progress).setVisibility(View.VISIBLE);
        this.webView.loadUrl(new HomeAssistantClient(url).authorizeUrl(this.expectedState));
    }

    private void closeLogin() {
        if (this.webView != null) {
            this.webView.stopLoading();
            this.webView.loadUrl("about:blank");
        }
        this.loginOverlay.setVisibility(View.GONE);
    }

    /** True when the URL was our redirect, which the WebView must then not load. */
    private boolean maybeFinishLogin(final String url) {
        if (this.expectedState == null || !url.startsWith(HomeAssistantClient.REDIRECT_URI)) {
            return false;
        }
        final String code = HomeAssistantClient.codeFromRedirect(url, this.expectedState);
        this.expectedState = null;
        this.closeLogin();
        if (code == null) {
            Toast.makeText(this, R.string.home_assistant_login_failed, Toast.LENGTH_LONG).show();
            return true;
        }
        final String baseUrl = this.pendingUrl;
        this.status.setText(R.string.home_assistant_connecting);
        this.lifetime.add(Single.fromCallable(() ->
                        new HomeAssistantClient(baseUrl).exchangeCode(code, System.currentTimeMillis()))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(tokens -> {
                    if (tokens.refreshToken == null) {
                        Toast.makeText(this, R.string.home_assistant_login_failed, Toast.LENGTH_LONG).show();
                        this.showState();
                        return;
                    }
                    this.settings.link(baseUrl, tokens.refreshToken);
                    BackgroundRefreshJob.sync(this);
                    this.showState();
                    this.sendEverythingNow();
                }, error -> {
                    Log.w(TAG, "Home Assistant sign-in failed", error);
                    Toast.makeText(this, this.getString(R.string.home_assistant_error, error.getMessage()),
                            Toast.LENGTH_LONG).show();
                    this.showState();
                }));
        return true;
    }

    private void sendEverythingNow() {
        this.sendNow.setEnabled(false);
        this.lifetime.add(Single.fromCallable(() -> new HomeAssistantPublisher(this).publishAllNow())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(count -> {
                    this.sendNow.setEnabled(true);
                    Toast.makeText(this, this.getString(R.string.home_assistant_sent, count), Toast.LENGTH_LONG).show();
                    this.showState();
                }, error -> {
                    this.sendNow.setEnabled(true);
                    Log.w(TAG, "Sending to Home Assistant failed", error);
                    Toast.makeText(this, this.getString(R.string.home_assistant_error, error.getMessage()),
                            Toast.LENGTH_LONG).show();
                    this.showState();
                }));
    }
}
