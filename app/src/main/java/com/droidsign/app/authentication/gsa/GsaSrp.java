package com.droidsign.app.authentication.gsa;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Client side of the SRP-6a variant used by Apple's GrandSlam (GSA) service:
 * RFC 5054 2048-bit group, SHA-256, padded A/B in u and k, and the identity left
 * out of x (x = H(s | H(":" | p))).
 */
public final class GsaSrp {

    private static final String N_HEX =
        "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050"
      + "A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50"
      + "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B8"
      + "55F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B"
      + "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748"
      + "544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6"
      + "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB6"
      + "94B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73";

    private static final BigInteger N = new BigInteger(N_HEX, 16);
    private static final BigInteger G = BigInteger.valueOf(2);
    private static final int WIDTH = 256;

    private final String username;
    private final BigInteger a;
    private final BigInteger bigA;
    private byte[] sessionKey;
    private byte[] m1;

    public GsaSrp(String username) {
        this(username, randomBytes(32));
    }

    /** Fixed private value, for tests only. */
    public GsaSrp(String username, byte[] privateA) {
        this.username = username;
        this.a = new BigInteger(1, privateA);
        this.bigA = G.modPow(a, N);
    }

    /** A, as minimal unsigned big-endian bytes. */
    public byte[] publicA() {
        return unsigned(bigA);
    }

    /** Returns M1, or null if the server's B is invalid. */
    public byte[] processChallenge(byte[] derivedPassword, byte[] salt, byte[] bBytes) {
        BigInteger b = new BigInteger(1, bBytes);
        if (b.mod(N).signum() == 0) return null;

        BigInteger k = new BigInteger(1, sha256(concat(unsigned(N), pad(G))));
        BigInteger u = new BigInteger(1, sha256(concat(pad(bigA), pad(b))));
        if (u.signum() == 0) return null;

        byte[] inner = sha256(concat(":".getBytes(StandardCharsets.UTF_8), derivedPassword));
        BigInteger x = new BigInteger(1, sha256(concat(salt, inner)));
        BigInteger v = G.modPow(x, N);

        BigInteger base = b.subtract(k.multiply(v)).mod(N);
        BigInteger exp = a.add(u.multiply(x));
        BigInteger s = base.modPow(exp, N);

        sessionKey = sha256(unsigned(s));

        byte[] hn = sha256(unsigned(N));
        byte[] hg = sha256(pad(G));
        byte[] xored = new byte[hn.length];
        for (int i = 0; i < xored.length; i++) xored[i] = (byte) (hn[i] ^ hg[i]);

        byte[] hi = sha256(username.getBytes(StandardCharsets.UTF_8));
        m1 = sha256(concat(xored, hi, salt, unsigned(bigA), unsigned(b), sessionKey));
        return m1;
    }

    /**
     * Checks the server's proof M2 = H(A | M1 | K). Both the minimal and the padded form of A
     * are accepted because implementations differ; callers should additionally rely on the
     * session data decrypting correctly, which also proves the server knows K.
     */
    public boolean verifySession(byte[] m2) {
        if (sessionKey == null || m1 == null || m2 == null) return false;
        byte[] minimal = sha256(concat(unsigned(bigA), m1, sessionKey));
        byte[] padded = sha256(concat(pad(bigA), m1, sessionKey));
        return MessageDigest.isEqual(minimal, m2) || MessageDigest.isEqual(padded, m2);
    }

    public byte[] sessionKey() {
        return sessionKey == null ? null : sessionKey.clone();
    }

    // ---- password / session helpers -------------------------------------------------------

    public static byte[] derivePassword(String password, byte[] salt, int iterations, String protocol) {
        byte[] p = sha256(password.getBytes(StandardCharsets.UTF_8));
        if ("s2k_fo".equals(protocol)) {
            p = toHex(p).getBytes(StandardCharsets.US_ASCII);
        } else if (!"s2k".equals(protocol)) {
            throw new IllegalArgumentException("Unsupported protocol: " + protocol);
        }
        return pbkdf2Sha256(p, salt, iterations);
    }

    public static byte[] sessionSubKey(byte[] sessionKey, String name) {
        return hmac(sessionKey, name.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] decryptSpd(byte[] sessionKey, byte[] data) {
        try {
            byte[] key = sessionSubKey(sessionKey, "extra data key:");
            byte[] iv = Arrays.copyOf(sessionSubKey(sessionKey, "extra data iv:"), 16);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("Could not decrypt session data", e);
        }
    }

    // ---- primitives -------------------------------------------------------------------------

    /** PBKDF2-HMAC-SHA256 producing one 32-byte block (the key may be arbitrary bytes). */
    static byte[] pbkdf2Sha256(byte[] password, byte[] salt, int iterations) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(password, "HmacSHA256"));
            mac.update(salt);
            mac.update(new byte[] {0, 0, 0, 1});
            byte[] u = mac.doFinal();
            byte[] t = u.clone();
            for (int i = 1; i < iterations; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < t.length; j++) t[j] ^= u[j];
            }
            return t;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] concat(byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) len += p.length;
        byte[] out = new byte[len];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    static byte[] unsigned(BigInteger v) {
        byte[] raw = v.toByteArray();
        if (raw.length > 1 && raw[0] == 0) return Arrays.copyOfRange(raw, 1, raw.length);
        return raw;
    }

    static byte[] pad(BigInteger v) {
        byte[] raw = unsigned(v);
        if (raw.length >= WIDTH) return raw;
        byte[] out = new byte[WIDTH];
        System.arraycopy(raw, 0, out, WIDTH - raw.length, raw.length);
        return out;
    }

    static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static byte[] randomBytes(int n) {
        byte[] out = new byte[n];
        new SecureRandom().nextBytes(out);
        return out;
    }
}
