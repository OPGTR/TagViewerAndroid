package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import java.io.IOException;

import dev.wander.android.opentagviewer.source.ExtraSourcesSettings;

/**
 * The Samsung sign-in as stored: the renewable tokens, who they belong to, this install's device
 * id towards Samsung, and a sign-in on its way through the browser. Kept in the extra sources'
 * settings, tokens encrypted there, so erasing them clears all of it.
 */
public final class SamsungSession implements SmartThingsFind.TokenStore {
    static final String ACCESS = ExtraSourcesSettings.SAMSUNG_ACCESS;
    static final String REFRESH = ExtraSourcesSettings.SAMSUNG_REFRESH;
    static final String USER = "samsung_user_id";
    static final String AUTH_SERVER = "samsung_auth_server";
    static final String DEVICE_ID = "samsung_device_id";
    static final String INSTALLED_APP = "samsung_installed_app";
    static final String PENDING_STATE = "samsung_pending_state";
    static final String PENDING_VERIFIER = ExtraSourcesSettings.SAMSUNG_PENDING_VERIFIER;
    static final String STATE = "samsung_state";
    static final String EXPIRED = "expired";
    static final String LAST_PROBLEM = "samsung_last_problem";
    /** {@link #lastProblem()} when Samsung answered, with no location in the answer. */
    public static final String NO_LOCATION = "no_location";

    private final ExtraSourcesSettings settings;

    public SamsungSession(final ExtraSourcesSettings settings) {
        this.settings = settings;
    }

    public boolean isSignedIn() {
        return !this.settings.get(REFRESH).isEmpty();
    }

    public boolean isExpired() {
        return EXPIRED.equals(this.settings.get(STATE));
    }

    public void markExpired() {
        this.settings.put(STATE, EXPIRED);
    }

    public void markWorking() {
        if (this.isExpired()) {
            this.settings.put(STATE, "");
        }
    }

    /** A sign-in about to go through the browser; kept in case this app is closed meanwhile. */
    public SamsungAuth.Pending begin() {
        final String existing = this.settings.get(DEVICE_ID);
        final SamsungAuth.Pending pending = SamsungAuth.newPending(existing.isEmpty() ? null : existing);
        this.settings.put(DEVICE_ID, pending.deviceId);
        this.settings.put(PENDING_STATE, pending.state);
        this.settings.put(PENDING_VERIFIER, pending.codeVerifier);
        return pending;
    }

    @Nullable
    public SamsungAuth.Pending pending() {
        final String state = this.settings.get(PENDING_STATE);
        final String verifier = this.settings.get(PENDING_VERIFIER);
        if (state.isEmpty() || verifier.isEmpty()) {
            return null;
        }
        return new SamsungAuth.Pending(state, verifier, this.deviceId());
    }

    public void signedIn(final SamsungAuth.Tokens tokens) {
        this.renewed(tokens);
        this.settings.put(USER, tokens.userId);
        this.settings.put(AUTH_SERVER, tokens.authServerUrl);
        this.settings.put(PENDING_STATE, "");
        this.settings.put(PENDING_VERIFIER, "");
        this.settings.put(INSTALLED_APP, "");
        this.settings.put(STATE, "");
    }

    /**
     * What went wrong the last time a SmartTag's location was asked for - empty if it worked, or
     * {@link #NO_LOCATION}. The map swallows a failing source so the others still show, so this
     * is the only place the reason surfaces: the Samsung screen shows it.
     */
    public String lastProblem() {
        return this.settings.get(LAST_PROBLEM);
    }

    public void lastProblem(@Nullable final String problem) {
        this.settings.put(LAST_PROBLEM, problem == null ? "" : problem);
    }

    public void signOut() {
        for (final String key : new String[] {ACCESS, REFRESH, USER, AUTH_SERVER, INSTALLED_APP,
                PENDING_STATE, PENDING_VERIFIER, STATE, LAST_PROBLEM}) {
            this.settings.put(key, "");
        }
    }

    @Override
    public SamsungAuth.Tokens tokens() throws IOException {
        if (!this.isSignedIn()) {
            throw new SamsungFindApi.SessionExpiredException("Not signed in to Samsung");
        }
        return new SamsungAuth.Tokens(this.settings.get(ACCESS), this.settings.get(REFRESH),
                this.settings.get(USER), this.settings.get(AUTH_SERVER));
    }

    @Override
    public void renewed(final SamsungAuth.Tokens tokens) {
        this.settings.put(ACCESS, tokens.accessToken);
        this.settings.put(REFRESH, tokens.refreshToken);
    }

    @Nullable
    @Override
    public String installedAppId() {
        final String id = this.settings.get(INSTALLED_APP);
        return id.isEmpty() ? null : id;
    }

    @Override
    public void installedAppId(final String id) {
        this.settings.put(INSTALLED_APP, id);
    }

    @Override
    public String deviceId() {
        return this.settings.get(DEVICE_ID);
    }
}
