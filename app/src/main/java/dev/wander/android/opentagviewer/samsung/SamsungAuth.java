package dev.wander.android.opentagviewer.samsung;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signing in to a Samsung account in the person's own browser, and turning that into tokens this
 * app can keep and renew.
 *
 * <p><b>Why a browser.</b> Samsung accounts created with Google can only be entered through Google,
 * and Google refuses to sign in inside an app's embedded page. A real browser is allowed. So the
 * app builds Samsung's sign-in address, the person signs in wherever they like - with Google, a
 * password, a passkey - and Samsung sends the browser back to an address only this app answers.
 *
 * <p><b>Whose sign-in this is.</b> Samsung only hands sign-ins to clients it knows, so this reuses
 * the client and return address of the SmartThings app for Windows, exactly as the Home Assistant
 * integration HA-SmartThings-Find (PixelShober's fork, 2026) does - which is where every constant
 * and step here comes from. The flow:
 *
 * <ol>
 *   <li>{@code getEntryPoint} gives the sign-in page and a public key; the request parameters
 *   are encrypted to that key ({@link #encryptServiceParameters}).</li>
 *   <li>Samsung returns to {@link #REDIRECT_URI} with a code, encrypted with the {@code state}
 *   this app chose ({@link Return#parse}).</li>
 *   <li>The code becomes a master token ({@code authenticate}), and the master token a renewable
 *   SmartThings token ({@code authorize} then {@code token}).</li>
 * </ol>
 *
 * <p>Reverse-engineered, so it can change under us; then the sign-in fails with Samsung's own
 * answer in the message. Blocking; call from a background thread. Pure Java, tested on the JVM.
 */
public final class SamsungAuth {

    public static final String ENTRY_POINT = "https://account.samsung.com/accounts/ANDROIDSDK/getEntryPoint";

    /** The SmartThings app for Windows's return address: what Samsung sends the browser back to. */
    public static final String REDIRECT_SCHEME = "ms-app";
    public static final String REDIRECT_HOST =
            "s-1-15-2-4027708247-2189610-1983755848-2937435718-1578786913-2158692839-1974417358";
    public static final String REDIRECT_URI = REDIRECT_SCHEME + "://" + REDIRECT_HOST;

    static final String CLIENT_ID_AUTH = "yfrtglt53o";
    static final String CLIENT_ID_SMARTTHINGS = "6iado3s6jc";
    static final String SCOPE_SMARTTHINGS = "iot.client";

    private static final int TIMEOUT_MS = 25_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What has to survive the trip through the browser - possibly a restart of this app. */
    public static final class Pending {
        public final String state;
        public final String codeVerifier;
        public final String deviceId;

        public Pending(final String state, final String codeVerifier, final String deviceId) {
            this.state = state;
            this.codeVerifier = codeVerifier;
            this.deviceId = deviceId;
        }
    }

    /** The decrypted contents of Samsung's return. */
    public static final class Return {
        public final String code;
        public final String authServerUrl;
        public final String loginId;

        Return(final String code, final String authServerUrl, final String loginId) {
            this.code = code;
            this.authServerUrl = authServerUrl;
            this.loginId = loginId;
        }

        /**
         * Reads Samsung's return address. Its {@code state} is encrypted with the state this app
         * sent, and the other values with that state's decryption.
         *
         * @throws IOException when it is not a return for this sign-in, or carries no code
         */
        public static Return parse(final String url, final String expectedState) throws IOException {
            final Map<String, String> params = new LinkedHashMap<>();
            try {
                final URI uri = new URI(url);
                addQuery(params, uri.getRawQuery());
                addQuery(params, uri.getRawFragment());
            } catch (final URISyntaxException e) {
                throw new IOException("Samsung's return address could not be read", e);
            }
            if (params.containsKey("error")) {
                throw new IOException("Samsung refused the sign-in: " + params.get("error")
                        + (params.containsKey("error_description") ? " - " + params.get("error_description") : ""));
            }
            String code = params.getOrDefault("code", "");
            String authServer = params.getOrDefault("auth_server_url", "");
            String loginId = params.getOrDefault("retValue", "");
            final String state = params.getOrDefault("state", "");
            if (!state.isEmpty()) {
                final String decryptedState = decrypt(state, expectedState);
                if (decryptedState == null) {
                    throw new IOException("This return does not belong to the sign-in this app started");
                }
                code = orElse(decrypt(code, decryptedState), code);
                authServer = orElse(decrypt(authServer, decryptedState), authServer);
                loginId = orElse(decrypt(loginId, decryptedState), loginId);
            }
            if (!authServer.isEmpty() && !authServer.startsWith("http")) {
                authServer = "https://" + authServer;
            }
            if (code.isEmpty() || authServer.isEmpty()) {
                throw new IOException("Samsung's return carried no sign-in code");
            }
            return new Return(code, authServer, loginId);
        }
    }

    /** The renewable SmartThings tokens, and who they belong to. */
    public static final class Tokens {
        public final String accessToken;
        public final String refreshToken;
        public final String userId;
        public final String authServerUrl;

        public Tokens(final String accessToken, final String refreshToken, final String userId,
                      final String authServerUrl) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
            this.userId = userId;
            this.authServerUrl = authServerUrl;
        }
    }

    /** How this phone describes itself to Samsung: its real make and model. */
    public static final class Device {
        final String model;
        final String name;
        final String osVersion;
        final String countryCode;

        public Device(final String model, final String name, final String osVersion, final String countryCode) {
            this.model = model;
            this.name = name;
            this.osVersion = osVersion;
            this.countryCode = countryCode;
        }
    }

    private final String entryPoint;

    public SamsungAuth() {
        this(ENTRY_POINT);
    }

    /** For {@code SamsungAuthTest}, against a fake Samsung on 127.0.0.1. */
    SamsungAuth(final String entryPoint) {
        this.entryPoint = entryPoint;
    }

    public static Pending newPending(@Nullable final String existingDeviceId) {
        return new Pending(randomAlphanumeric(20), base64Url(randomBytes(32)),
                existingDeviceId != null ? existingDeviceId : hex(randomBytes(16)));
    }

    /** Asks Samsung where to sign in, and builds the address to open in the browser. */
    public String signInUrl(final Pending pending, final Device device) throws IOException, GeneralSecurityException {
        final JSONObject entry;
        try {
            entry = new JSONObject(get(this.entryPoint));
        } catch (final JSONException e) {
            throw new IOException("Samsung's sign-in entry point was not understood", e);
        }
        final String signIn = entry.optString("signInURI", "");
        final String key = entry.optString("pkiPublicKey", "");
        final int rounds = Integer.parseInt(entry.optString("chkDoNum", "0"));
        if (signIn.isEmpty() || key.isEmpty() || rounds <= 0) {
            throw new IOException("Samsung's sign-in entry point is missing what the sign-in needs");
        }
        final PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(B64.decode(key)));
        final String parameters = encryptServiceParameters(serviceParameters(pending, device), rounds, publicKey);
        return signIn + "?locale=" + device.countryCode + "&svcParam=" + parameters + "&mode=C";
    }

    static String serviceParameters(final Pending pending, final Device device) {
        try {
            return new JSONObject()
                    .put("clientId", CLIENT_ID_AUTH)
                    .put("code_challenge", codeChallenge(pending.codeVerifier))
                    .put("code_challenge_method", "S256")
                    .put("competitorDeviceYNFlag", "Y")
                    .put("countryCode", device.countryCode)
                    .put("deviceInfo", "Google|com.android.chrome")
                    .put("deviceModelID", device.model)
                    .put("deviceName", device.name)
                    .put("deviceOSVersion", device.osVersion)
                    .put("devicePhysicalAddressText", "ANID:" + pending.deviceId)
                    .put("deviceType", "APP")
                    .put("deviceUniqueID", pending.deviceId)
                    .put("redirect_uri", REDIRECT_URI)
                    .put("replaceableClientConnectYN", "N")
                    .put("replaceableClientId", "")
                    .put("replaceableDevicePhysicalAddressText", "")
                    .put("responseEncryptionType", "1")
                    .put("responseEncryptionYNFlag", "Y")
                    .put("scope", "")
                    .put("state", pending.state)
                    .put("svcIptLgnID", "")
                    .put("iosYNFlag", "Y")
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Samsung's parameter envelope: a key derived by PBKDF2 from the round count Samsung chose,
     * sent to Samsung under its RSA key, and the parameters under AES-CBC with that key.
     */
    static String encryptServiceParameters(final String json, final int rounds, final PublicKey publicKey)
            throws GeneralSecurityException {
        final byte[] roundsHash = MessageDigest.getInstance("SHA-256")
                .digest(String.valueOf(rounds).getBytes(StandardCharsets.UTF_8));
        final byte[] password = B64.encode(roundsHash).getBytes(StandardCharsets.US_ASCII);
        final byte[] derived = pbkdf2Sha256(password, randomBytes(16), rounds, 16);

        final Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.ENCRYPT_MODE, publicKey);
        final byte[] wrappedKey = rsa.doFinal(B64.encode(derived).getBytes(StandardCharsets.US_ASCII));

        final byte[] iv = randomBytes(16);
        final Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(derived, "AES"), new IvParameterSpec(iv));
        final byte[] body = aes.doFinal(json.getBytes(StandardCharsets.UTF_8));

        final String envelope;
        try {
            envelope = new JSONObject()
                    .put("chkDoNum", String.valueOf(rounds))
                    .put("svcEncParam", B64.encode(body))
                    .put("svcEncKY", B64.encode(wrappedKey))
                    .put("svcEncIV", hex(iv))
                    .toString();
        } catch (final JSONException e) {
            throw new IllegalStateException(e);
        }
        return encode(B64.encode(envelope.getBytes(StandardCharsets.UTF_8)));
    }

    /** PBKDF2-HMAC-SHA256, written out: the platform's only has it from Android 8. */
    static byte[] pbkdf2Sha256(final byte[] password, final byte[] salt, final int rounds, final int length)
            throws GeneralSecurityException {
        final Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));
        final byte[] out = new byte[length];
        int written = 0;
        for (int block = 1; written < length; block++) {
            mac.update(salt);
            mac.update(new byte[] {(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
            byte[] u = mac.doFinal();
            final byte[] t = u.clone();
            for (int i = 1; i < rounds; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) {
                    t[j] ^= u[j];
                }
            }
            final int n = Math.min(t.length, length - written);
            System.arraycopy(t, 0, out, written, n);
            written += n;
        }
        return out;
    }

    /**
     * Samsung's return values: hex AES-ECB, keyed with a state string padded with zeros or cut to
     * sixteen bytes. Null when it does not decrypt - a value that was never encrypted, or the
     * wrong key.
     */
    @Nullable
    static String decrypt(final String hexValue, final String keyText) {
        if (hexValue == null || hexValue.isEmpty() || hexValue.length() % 32 != 0 || !hexValue.matches("[0-9a-fA-F]+")) {
            return null;
        }
        try {
            final byte[] key = new byte[16];
            final byte[] k = keyText.getBytes(StandardCharsets.UTF_8);
            System.arraycopy(k, 0, key, 0, Math.min(16, k.length));
            final Cipher aes = Cipher.getInstance("AES/ECB/PKCS5Padding");
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"));
            return new String(aes.doFinal(unhex(hexValue)), StandardCharsets.UTF_8);
        } catch (final GeneralSecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    /** The return's code, through the master token, to renewable SmartThings tokens. */
    public Tokens finish(final Pending pending, final Return returned) throws IOException {
        final JSONObject master = json(post(returned.authServerUrl + "/auth/oauth2/authenticate", form(
                "grant_type", "authorization_code",
                "serviceType", "M",
                "client_id", CLIENT_ID_AUTH,
                "code", returned.code,
                "code_verifier", pending.codeVerifier,
                "username", returned.loginId,
                "physical_address_text", pending.deviceId)));
        final String masterToken = firstOf(master, "userauth_token", "userAuthToken");
        final String userId = firstOf(master, "userId", "user_id");
        final String loginId = orElse(firstOf(master, "loginId", "login_id"), returned.loginId);
        if (masterToken == null || userId == null) {
            throw new IOException("Samsung's sign-in answer carried no account");
        }

        final String verifier = base64Url(randomBytes(32));
        final Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", CLIENT_ID_SMARTTHINGS);
        query.put("scope", SCOPE_SMARTTHINGS);
        query.put("code_challenge", codeChallenge(verifier));
        query.put("code_challenge_method", "S256");
        query.put("userauth_token", masterToken);
        query.put("serviceType", "M");
        query.put("childAccountSupported", "Y");
        query.put("physical_address_text", pending.deviceId);
        query.put("login_id", loginId);
        JSONObject authorized = json(get(returned.authServerUrl + "/auth/oauth2/v2/authorize?" + formOf(query)));
        String code = firstOf(authorized, "code");
        if (code == null && "N".equals(authorized.optString("privacyAccepted"))) {
            // As the integration found: some accounts answer this only without the login id.
            query.remove("login_id");
            authorized = json(get(returned.authServerUrl + "/auth/oauth2/v2/authorize?" + formOf(query)));
            code = firstOf(authorized, "code");
        }
        if (code == null) {
            throw new IOException("Samsung did not authorise SmartThings for this account");
        }
        final JSONObject token = json(post(returned.authServerUrl + "/auth/oauth2/token", form(
                "grant_type", "authorization_code",
                "client_id", CLIENT_ID_SMARTTHINGS,
                "code", code,
                "code_verifier", verifier,
                "physical_address_text", pending.deviceId)));
        final String access = firstOf(token, "access_token");
        final String refresh = firstOf(token, "refresh_token");
        if (access == null || refresh == null) {
            throw new IOException("Samsung's token answer carried no token");
        }
        return new Tokens(access, refresh, userId, returned.authServerUrl);
    }

    /** A new access token. Samsung renews the refresh token too, and the old one stops working. */
    public static Tokens refresh(final Tokens tokens) throws IOException {
        final JSONObject answer = json(post(tokens.authServerUrl + "/auth/oauth2/token", form(
                "grant_type", "refresh_token",
                "refresh_token", tokens.refreshToken,
                "client_id", CLIENT_ID_SMARTTHINGS)));
        final String access = firstOf(answer, "access_token");
        if (access == null) {
            throw new SamsungFindApi.SessionExpiredException("Samsung would not renew the sign-in");
        }
        return new Tokens(access, orElse(firstOf(answer, "refresh_token"), tokens.refreshToken),
                tokens.userId, tokens.authServerUrl);
    }

    // ---- small helpers ----

    static String codeChallenge(final String verifier) {
        try {
            return base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (final GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void addQuery(final Map<String, String> into, @Nullable final String raw) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        for (final String pair : raw.split("&")) {
            final int eq = pair.indexOf('=');
            final String k = decode(eq < 0 ? pair : pair.substring(0, eq));
            into.put(k, eq < 0 ? "" : decode(pair.substring(eq + 1)));
        }
    }

    @Nullable
    private static String firstOf(final JSONObject o, final String... keys) {
        for (final String k : keys) {
            final String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return null;
    }

    private static String orElse(@Nullable final String value, final String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static String form(final String... keyValues) {
        final Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return formOf(map);
    }

    private static String formOf(final Map<String, String> map) {
        final StringBuilder sb = new StringBuilder();
        for (final Map.Entry<String, String> e : map.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(encode(e.getKey())).append('=').append(encode(e.getValue() == null ? "" : e.getValue()));
        }
        return sb.toString();
    }

    private static JSONObject json(final String body) throws IOException {
        try {
            return new JSONObject(body);
        } catch (final JSONException e) {
            throw new IOException("Samsung's answer was not understood", e);
        }
    }

    static String get(final String url) throws IOException {
        return request("GET", url, null);
    }

    static String post(final String url, final String form) throws IOException {
        return request("POST", url, form);
    }

    private static String request(final String method, final String url, @Nullable final String form) throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept", "application/json");
            if (form != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(form.getBytes(StandardCharsets.UTF_8));
                }
            }
            final int status = c.getResponseCode();
            final InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            final String body = in == null ? "" : readAll(in);
            if (status == 400 || status == 401) {
                throw new SamsungFindApi.SessionExpiredException("Samsung refused the sign-in (HTTP " + status + "): "
                        + body.substring(0, Math.min(200, body.length())));
            }
            if (status >= 400) {
                throw new IOException("Samsung answered HTTP " + status + ": " + body.substring(0, Math.min(200, body.length())));
            }
            return body;
        } finally {
            c.disconnect();
        }
    }

    static String readAll(final InputStream in) throws IOException {
        try (InputStream stream = in) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = stream.read(buffer)) != -1) {
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    static String encode(final String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (final UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String decode(final String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (final UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }

    static byte[] randomBytes(final int n) {
        final byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    static String randomAlphanumeric(final int n) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        final StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    static String base64Url(final byte[] bytes) {
        return B64.encodeUrlNoPadding(bytes);
    }

    static String hex(final byte[] bytes) {
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }

    static byte[] unhex(final String s) {
        final byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
