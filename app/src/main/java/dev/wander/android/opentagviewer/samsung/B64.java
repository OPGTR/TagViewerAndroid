package dev.wander.android.opentagviewer.samsung;

import java.io.ByteArrayOutputStream;

/**
 * Base64, standard and URL-safe. {@code java.util.Base64} only exists from Android 8 and the app
 * runs on 7; {@code android.util.Base64} is a stub in JVM tests. Small enough to own.
 */
final class B64 {
    private static final char[] STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final char[] URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    private B64() {
    }

    static String encode(final byte[] data) {
        return encode(data, STD, true);
    }

    static String encodeUrlNoPadding(final byte[] data) {
        return encode(data, URL, false);
    }

    private static String encode(final byte[] data, final char[] alphabet, final boolean pad) {
        final StringBuilder sb = new StringBuilder((data.length + 2) / 3 * 4);
        for (int i = 0; i < data.length; i += 3) {
            final int b0 = data[i] & 0xff;
            final int b1 = i + 1 < data.length ? data[i + 1] & 0xff : 0;
            final int b2 = i + 2 < data.length ? data[i + 2] & 0xff : 0;
            sb.append(alphabet[b0 >>> 2]);
            sb.append(alphabet[((b0 & 3) << 4) | (b1 >>> 4)]);
            if (i + 1 < data.length) {
                sb.append(alphabet[((b1 & 15) << 2) | (b2 >>> 6)]);
            } else if (pad) {
                sb.append('=');
            }
            if (i + 2 < data.length) {
                sb.append(alphabet[b2 & 63]);
            } else if (pad) {
                sb.append('=');
            }
        }
        return sb.toString();
    }

    /** Standard or URL-safe, padded or not; whitespace ignored. */
    static byte[] decode(final String text) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            final int v;
            if (c >= 'A' && c <= 'Z') {
                v = c - 'A';
            } else if (c >= 'a' && c <= 'z') {
                v = c - 'a' + 26;
            } else if (c >= '0' && c <= '9') {
                v = c - '0' + 52;
            } else if (c == '+' || c == '-') {
                v = 62;
            } else if (c == '/' || c == '_') {
                v = 63;
            } else if (c == '=' || Character.isWhitespace(c)) {
                continue;
            } else {
                throw new IllegalArgumentException("Not Base64: " + c);
            }
            buffer = (buffer << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >>> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }
}
