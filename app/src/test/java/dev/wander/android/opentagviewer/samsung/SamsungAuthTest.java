package dev.wander.android.opentagviewer.samsung;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import dev.wander.android.opentagviewer.source.FakeGooglefindServer;

/** Signing in to Samsung in the browser: the envelope, the return, and the token exchange. */
public class SamsungAuthTest {

    private FakeGooglefindServer samsung;

    @Before
    public void start() throws IOException {
        this.samsung = new FakeGooglefindServer();
    }

    @After
    public void stop() throws IOException {
        this.samsung.close();
    }

    private static String encryptLikeSamsung(final String plain, final String keyText) throws Exception {
        final byte[] key = new byte[16];
        final byte[] k = keyText.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(k, 0, key, 0, Math.min(16, k.length));
        final Cipher aes = Cipher.getInstance("AES/ECB/PKCS5Padding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return SamsungAuth.hex(aes.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
    }

    // --- the envelope ---------------------------------------------------------------------------

    @Test
    public void theHandWrittenPbkdf2MatchesTheJdks() throws Exception {
        final byte[] password = "MTIzNDU=".getBytes(StandardCharsets.US_ASCII);
        final byte[] salt = SamsungAuth.unhex("00112233445566778899aabbccddeeff");
        final byte[] ours = SamsungAuth.pbkdf2Sha256(password, salt, 1000, 16);
        final byte[] jdk = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(
                new PBEKeySpec(new String(password, StandardCharsets.US_ASCII).toCharArray(), salt, 1000, 128))
                .getEncoded();
        assertArrayEquals(jdk, ours);
    }

    /** Samsung, holding the private key, can open the envelope and read the parameters. */
    @Test
    public void theParametersCanBeOpenedWithSamsungsKey() throws Exception {
        final KeyPair pair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        final String sent = SamsungAuth.encryptServiceParameters("{\"clientId\":\"x\"}", 2000, pair.getPublic());

        final JSONObject envelope = new JSONObject(new String(Base64.getDecoder().decode(
                URLDecoder.decode(sent, "UTF-8")), StandardCharsets.UTF_8));
        assertEquals("2000", envelope.getString("chkDoNum"));
        final Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.DECRYPT_MODE, pair.getPrivate());
        final byte[] key = Base64.getDecoder().decode(rsa.doFinal(Base64.getDecoder().decode(envelope.getString("svcEncKY"))));
        assertEquals(16, key.length);
        final Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(SamsungAuth.unhex(envelope.getString("svcEncIV"))));
        assertEquals("{\"clientId\":\"x\"}", new String(aes.doFinal(
                Base64.getDecoder().decode(envelope.getString("svcEncParam"))), StandardCharsets.UTF_8));
    }

    @Test
    public void theSignInAddressCarriesTheEnvelopeForTheReturnAddress() throws Exception {
        final KeyPair pair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        this.samsung.answer("/entry", 200, new JSONObject()
                .put("signInURI", "https://account.samsung.com/iam/signin")
                .put("pkiPublicKey", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()))
                .put("chkDoNum", "1500").toString());
        final SamsungAuth.Pending pending = SamsungAuth.newPending(null);
        final SamsungAuth.Device device = new SamsungAuth.Device("SM-S938B", "samsung SM-S938B", "35", "fr");
        final String url = new SamsungAuth(this.samsung.url() + "/entry").signInUrl(pending, device);
        assertTrue(url, url.startsWith("https://account.samsung.com/iam/signin?locale=fr&svcParam="));
        assertTrue(url.endsWith("&mode=C"));
        final JSONObject parameters = new JSONObject(SamsungAuth.serviceParameters(pending, device));
        assertEquals(SamsungAuth.REDIRECT_URI, parameters.getString("redirect_uri"));
        assertEquals(pending.state, parameters.getString("state"));
        assertEquals(SamsungAuth.codeChallenge(pending.codeVerifier), parameters.getString("code_challenge"));
        assertEquals("SM-S938B", parameters.getString("deviceModelID"));
    }

    // --- the return -----------------------------------------------------------------------------

    @Test
    public void theReturnIsDecryptedWithTheStateThisAppChose() throws Exception {
        final String ours = "AbCdEfGhIjKlMnOpQrSt";
        final String theirs = "server-state-1234";
        final String url = SamsungAuth.REDIRECT_URI + "?state=" + encryptLikeSamsung(theirs, ours)
                + "&code=" + encryptLikeSamsung("CODE42", theirs)
                + "&auth_server_url=" + encryptLikeSamsung("eu-auth2.samsungosp.com", theirs)
                + "&retValue=" + encryptLikeSamsung("someone@example.com", theirs);
        final SamsungAuth.Return r = SamsungAuth.Return.parse(url, ours);
        assertEquals("CODE42", r.code);
        assertEquals("https://eu-auth2.samsungosp.com", r.authServerUrl);
        assertEquals("someone@example.com", r.loginId);
    }

    /** A return for somebody else's sign-in, or a forged one, is refused rather than redeemed. */
    @Test
    public void aReturnForAnotherSignInIsRefused() throws Exception {
        final String url = SamsungAuth.REDIRECT_URI + "?state=" + encryptLikeSamsung("x", "someone-else-state")
                + "&code=" + encryptLikeSamsung("C", "x") + "&auth_server_url=a";
        assertThrows(IOException.class, () -> SamsungAuth.Return.parse(url, "AbCdEfGhIjKlMnOpQrSt"));
    }

    @Test
    public void anErrorReturnSaysWhy() {
        final IOException e = assertThrows(IOException.class, () -> SamsungAuth.Return.parse(
                SamsungAuth.REDIRECT_URI + "?error=access_denied&error_description=User+cancelled", "s"));
        assertTrue(e.getMessage(), e.getMessage().contains("User cancelled"));
    }

    @Test
    public void undecryptableValuesAreNull() {
        assertNull(SamsungAuth.decrypt("not-hex", "k"));
        assertNull(SamsungAuth.decrypt("", "k"));
        assertNull(SamsungAuth.decrypt("00112233445566778899aabbccddeeff", "wrong key"));
    }

    // --- the token exchange ---------------------------------------------------------------------

    @Test
    public void theCodeBecomesRenewableSmartThingsTokens() throws Exception {
        this.samsung.answer("/auth/oauth2/authenticate", 200, "{\"userauth_token\":\"MASTER\",\"userId\":\"u42\"}");
        this.samsung.answer("/auth/oauth2/v2/authorize", 200, "{\"code\":\"AUTHCODE\"}");
        this.samsung.answer("/auth/oauth2/token", 200, "{\"access_token\":\"ACC\",\"refresh_token\":\"REF\"}");
        final SamsungAuth.Pending pending = new SamsungAuth.Pending("st", "verifier123", "dev99");
        final SamsungAuth.Tokens tokens = new SamsungAuth().finish(pending,
                SamsungAuth.Return.parse(SamsungAuth.REDIRECT_URI + "?code=C1&auth_server_url="
                        + this.samsung.url() + "&retValue=me%40example.com", "st"));
        assertEquals("ACC", tokens.accessToken);
        assertEquals("REF", tokens.refreshToken);
        assertEquals("u42", tokens.userId);

        final List<FakeGooglefindServer.Request> requests = this.samsung.requests();
        assertTrue(requests.get(0).body, requests.get(0).body.contains("code_verifier=verifier123"));
        assertTrue(requests.get(0).body.contains("username=me%40example.com"));
        assertTrue(requests.get(1).target, requests.get(1).target.contains("client_id=" + SamsungAuth.CLIENT_ID_SMARTTHINGS));
        assertTrue(requests.get(1).target.contains("userauth_token=MASTER"));
        assertTrue(requests.get(2).body, requests.get(2).body.contains("code=AUTHCODE"));
    }

    @Test
    public void aRefusedRenewalMeansSigningInAgain() {
        this.samsung.answer("/auth/oauth2/token", 400, "{\"error\":\"invalid_grant\"}");
        assertThrows(SamsungFindApi.SessionExpiredException.class, () -> SamsungAuth.refresh(
                new SamsungAuth.Tokens("A", "R", "u", this.samsung.url())));
    }

    @Test
    public void ownBase64MatchesTheJdks() {
        for (int n = 0; n < 40; n++) {
            final byte[] data = new byte[n];
            for (int i = 0; i < n; i++) {
                data[i] = (byte) (i * 37 + n);
            }
            assertEquals(Base64.getEncoder().encodeToString(data), B64.encode(data));
            assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(data), B64.encodeUrlNoPadding(data));
            assertArrayEquals(data, B64.decode(Base64.getEncoder().encodeToString(data)));
        }
    }
}
