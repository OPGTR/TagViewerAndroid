package dev.wander.android.opentagviewer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import java.util.List;
import java.util.ArrayList;
import android.webkit.WebChromeClient;
import android.os.Message;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import dev.wander.android.opentagviewer.samsung.SamsungFindApi;
import dev.wander.android.opentagviewer.samsung.SamsungSession;
import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.ui.importing.ExternalDeviceImporter;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import android.widget.FrameLayout;

/**
 * Settings -> Samsung SmartThings Find: sign in on Samsung's own website, in the app, then add
 * the account's SmartTags, phones, watches and earbuds to the map.
 *
 * <p><b>Why the website.</b> SmartThings Find has no public API. The website has one it uses
 * itself, and a session there is what the Home Assistant integrations read it with (see
 * {@link SamsungFindApi}). Signing in inside a WebView gets that session without the person
 * copying a cookie out of a desktop browser, which is how those integrations ask for it. The
 * password goes to Samsung's page and never through this app.
 *
 * <p>The WebView keeps Samsung's own cookies, so when the website session lapses, signing in
 * again is usually one tap: Samsung's account page remembers the person.
 */
public class SamsungFindActivity extends AppCompatActivity {
    private static final String TAG = SamsungFindActivity.class.getSimpleName();

    public static final String EXTRA_IMPORT_AFTER_SIGN_IN = "importAfterSignIn";

    private final CompositeDisposable lifetime = new CompositeDisposable();
    private ExtraSourcesSettings settings;
    private ExternalDeviceImporter importer;

    private TextView status;
    private Button connect;
    private Button importDevices;
    private Button disconnect;
    private View loginOverlay;
    private WebView webView;
    private boolean checking = false;
    private final List<WebView> popups = new ArrayList<>();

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
        this.importer = new ExternalDeviceImporter(this, this::showState);

        ((TextView) this.findViewById(R.id.samsung_find_explainer)).setText(R.string.samsung_find_explainer);
        this.status = this.findViewById(R.id.samsung_find_status);
        this.connect = this.findViewById(R.id.samsung_find_connect);
        this.importDevices = this.findViewById(R.id.samsung_find_import);
        this.disconnect = this.findViewById(R.id.samsung_find_disconnect);
        this.loginOverlay = this.findViewById(R.id.samsung_find_login);

        this.findViewById(R.id.samsung_find_back).setOnClickListener(v -> this.finish());
        this.findViewById(R.id.samsung_find_login_cancel).setOnClickListener(v -> this.closeLogin());
        this.connect.setOnClickListener(v -> this.startLogin());
        this.importDevices.setOnClickListener(v -> this.importer.importFromSamsung());
        this.disconnect.setOnClickListener(v -> {
            SamsungSession.signOut(this.settings);
            // Samsung's own cookies too, or the next sign-in would silently reuse the account.
            CookieManager.getInstance().removeAllCookies(null);
            this.showState();
        });

        this.getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (SamsungFindActivity.this.loginOverlay.getVisibility() == View.VISIBLE) {
                    if (!SamsungFindActivity.this.popups.isEmpty()) {
                        final WebView top = SamsungFindActivity.this.popups.get(
                                SamsungFindActivity.this.popups.size() - 1);
                        if (top.canGoBack()) {
                            top.goBack();
                        } else {
                            SamsungFindActivity.this.closePopup(top);
                        }
                    } else if (SamsungFindActivity.this.webView != null
                            && SamsungFindActivity.this.webView.canGoBack()) {
                        SamsungFindActivity.this.webView.goBack();
                    } else {
                        SamsungFindActivity.this.closeLogin();
                    }
                } else {
                    SamsungFindActivity.this.finish();
                }
            }
        });

        this.showState();
        if (this.getIntent().getBooleanExtra(EXTRA_IMPORT_AFTER_SIGN_IN, false)
                && !this.settings.isSamsungConfigured()) {
            this.startLogin();
        }
    }

    @Override
    protected void onDestroy() {
        this.lifetime.dispose();
        for (final WebView popup : this.popups) {
            popup.destroy();
        }
        if (this.webView != null) {
            this.webView.destroy();
        }
        super.onDestroy();
    }

    void showState() {
        final boolean signedIn = this.settings.isSamsungConfigured();
        final boolean expired = signedIn && SamsungSession.isExpired(this.settings);
        this.importDevices.setVisibility(signedIn && !expired ? View.VISIBLE : View.GONE);
        this.disconnect.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        this.connect.setVisibility(!signedIn || expired ? View.VISIBLE : View.GONE);
        this.connect.setText(expired ? R.string.samsung_find_reconnect : R.string.samsung_find_connect);
        this.status.setText(!signedIn ? R.string.samsung_find_not_signed_in
                : expired ? R.string.samsung_find_expired : R.string.samsung_find_signed_in);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setUpWebView() {
        if (this.webView != null) {
            return;
        }
        this.webView = new WebView(this);
        ((FrameLayout) this.findViewById(R.id.samsung_find_webview_holder)).addView(this.webView,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
        this.configure(this.webView);
        // "Continue with Google" and Samsung's other sign-in partners open their page in a new
        // window and report back to the page that opened it. A WebView ignores new windows unless
        // told otherwise, and Samsung's page then waits for that report forever: the endless spinner
        // on "finalising the sign-in". So windows are allowed, and each one gets a WebView of its own
        // laid over the first, with the opener relationship WebView keeps between them.
        this.webView.getSettings().setSupportMultipleWindows(true);
        this.webView.getSettings().setJavaScriptCanOpenWindowsAutomatically(true);
        this.webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(final WebView view, final boolean isDialog,
                                          final boolean isUserGesture, final Message resultMsg) {
                return SamsungFindActivity.this.openPopup(resultMsg);
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configure(final WebView view) {
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true);
        view.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(final WebView v, final String url) {
                SamsungFindActivity.this.findViewById(R.id.samsung_find_login_progress)
                        .setVisibility(View.INVISIBLE);
                SamsungFindActivity.this.checkForSession(url);
            }
        });
    }

    /** A sign-in partner's window, over the main page until it closes itself. */
    private boolean openPopup(final Message resultMsg) {
        final WebView popup = new WebView(this);
        this.configure(popup);
        popup.getSettings().setSupportMultipleWindows(true);
        popup.getSettings().setJavaScriptCanOpenWindowsAutomatically(true);
        popup.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(final WebView view, final boolean isDialog,
                                          final boolean isUserGesture, final Message msg) {
                return SamsungFindActivity.this.openPopup(msg);
            }

            @Override
            public void onCloseWindow(final WebView window) {
                SamsungFindActivity.this.closePopup(window);
            }
        });
        this.popups.add(popup);
        ((FrameLayout) this.findViewById(R.id.samsung_find_webview_holder)).addView(popup,
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
        ((WebView.WebViewTransport) resultMsg.obj).setWebView(popup);
        resultMsg.sendToTarget();
        return true;
    }

    private void closePopup(final WebView popup) {
        this.popups.remove(popup);
        ((FrameLayout) this.findViewById(R.id.samsung_find_webview_holder)).removeView(popup);
        popup.destroy();
        // The main page usually goes on to SmartThings Find once the partner window reports back.
        if (this.webView != null && this.webView.getUrl() != null) {
            this.checkForSession(this.webView.getUrl());
        }
    }

    private void closeAllPopups() {
        for (final WebView popup : new ArrayList<>(this.popups)) {
            this.closePopup(popup);
        }
    }

    private void startLogin() {
        this.setUpWebView();
        this.loginOverlay.setVisibility(View.VISIBLE);
        this.findViewById(R.id.samsung_find_login_progress).setVisibility(View.VISIBLE);
        this.webView.loadUrl(SamsungFindApi.SITE + "/");
    }

    private void closeLogin() {
        this.closeAllPopups();
        if (this.webView != null) {
            this.webView.stopLoading();
        }
        this.loginOverlay.setVisibility(View.GONE);
    }

    /**
     * Each time a SmartThings Find page finishes loading, sees whether its session is a signed-in
     * one. The landing page sets a session before anybody signs in, so having a cookie proves
     * nothing; the CSRF check is what says the person is in.
     */
    private void checkForSession(final String url) {
        if (this.checking || url == null || !url.startsWith(SamsungFindApi.SITE)) {
            return;
        }
        final String session = sessionCookie(CookieManager.getInstance().getCookie(SamsungFindApi.SITE));
        if (session == null) {
            return;
        }
        this.checking = true;
        this.lifetime.add(Completable.fromAction(() -> new SamsungFindApi(session).checkSession())
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> {
                    this.checking = false;
                    SamsungSession.store(this.settings, session);
                    this.closeLogin();
                    this.showState();
                    this.importer.importFromSamsung();
                }, error -> {
                    // Not signed in yet: the person is still on the page. Nothing to say.
                    this.checking = false;
                    Log.d(TAG, "No signed-in SmartThings Find session yet: " + error.getMessage());
                }));
    }

    /** {@code JSESSIONID} out of a {@code Cookie} header's worth of cookies. */
    @Nullable
    public static String sessionCookie(@Nullable final String cookies) {
        if (cookies == null) {
            return null;
        }
        for (final String part : cookies.split(";")) {
            final String trimmed = part.trim();
            if (trimmed.startsWith("JSESSIONID=")) {
                final String value = trimmed.substring("JSESSIONID=".length());
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }
}
