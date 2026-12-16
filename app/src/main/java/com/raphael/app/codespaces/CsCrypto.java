package com.raphael.app.codespaces;

import java.util.Base64;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/** Pure-Java NaCl crypto_box_seal (X25519 + Blake2b + XSalsa20-Poly1305) ve SHA-256 token turetimi. */
public class CsCrypto {
    private static final String SEED_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-";
    private static final SecureRandom RNG = new SecureRandom();
    private static final int[] SIGMA = {
        0x61707865, 0x3320646e, 0x79622d32, 0x6b206574
    };
    private static final long[] B2_IV = {
        0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
        0x510e527fade682d1L, 0x9b05688c2b3e6c1fL, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L
    };
    private static final int[][] B2_SIGMA = {
        {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15},
        {14,10,4,8,9,15,13,6,1,12,0,2,11,7,5,3},
        {11,8,12,0,5,2,15,13,10,14,3,6,7,1,9,4},
        {7,9,3,1,13,12,11,14,2,6,5,10,4,0,15,8},
        {9,0,5,7,2,4,10,15,14,1,11,12,6,8,3,13},
        {2,12,6,10,0,11,8,3,4,13,7,5,15,14,1,9},
        {12,5,1,15,14,13,4,10,0,7,6,3,9,2,8,11},
        {13,11,7,14,12,1,3,9,5,0,15,4,8,6,2,10},
        {6,15,14,9,11,3,0,8,12,2,13,7,1,4,10,5},
        {10,2,8,4,7,6,1,5,15,11,9,14,3,12,13,0},
        {0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15},
        {14,10,4,8,9,15,13,6,1,12,0,2,11,7,5,3}
    };

    public static String randomSeed() {
        StringBuilder sb = new StringBuilder(24);
        for (int i = 0; i < 24; i++) sb.append(SEED_CHARS.charAt(RNG.nextInt(SEED_CHARS.length())));
        return sb.toString();
    }

    public static String deriveToken(String seed, String csName) {
        if (seed == null || seed.trim().isEmpty() || csName == null || csName.trim().isEmpty()) return "";
        return sha256Hex32(seed.trim() + ":" + csName.trim());
    }

    public static String deriveMcpToken(String seed, String csName) {
        if (seed == null || seed.trim().isEmpty() || csName == null || csName.trim().isEmpty()) return "";
        return sha256Hex32(seed.trim() + ":mcp:" + csName.trim());
    }

    public static String randomHex32() {
        byte[] b = new byte[16];
        RNG.nextBytes(b);
        StringBuilder hex = new StringBuilder(32);
        for (byte x : b) {
            int v = x & 0xFF;
            if (v < 16) hex.append('0');
            hex.append(Integer.toHexString(v));
        }
        return hex.toString();
    }

    private static String sha256Hex32(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                int v = d[i] & 0xFF;
                if (v < 16) hex.append('0');
                hex.append(Integer.toHexString(v));
            }
            return hex.toString();
        } catch (Exception e) { return ""; }
    }

    public static String sealBoxBase64(byte[] msg, String recipientPubKeyBase64) throws Exception {
        byte[] pk = Base64.getDecoder().decode(recipientPubKeyBase64.trim());
        if (pk.length != 32) throw new IllegalArgumentException("Gecersiz acik anahtar");
        byte[] esk = new byte[32];
        RNG.nextBytes(esk);
        byte[] sealed = sealBox(msg, pk, esk);
        return Base64.getEncoder().encodeToString(sealed);
    }

    public static byte[] sealBox(byte[] msg, byte[] pk, byte[] esk) {
        byte[] epk = scalarMultBase(esk);
        byte[] shared = scalarMult(esk, pk);
        byte[] k = hsalsa20(new byte[16], shared);
        byte[] in = new byte[64];
        System.arraycopy(epk, 0, in, 0, 32);
        System.arraycopy(pk, 0, in, 32, 32);
        byte[] nonce = blake2b(in, 24);
        byte[] box = secretBox(msg, nonce, k);
        byte[] out = new byte[32 + box.length];
        System.arraycopy(epk, 0, out, 0, 32);
        System.arraycopy(box, 0, out, 32, box.length);
        return out;
    }

    // ---- Blake2b (unkeyed, <= 128 byte input)
    public static byte[] blake2b(byte[] in, int outLen) {
        long[] h = Arrays.copyOf(B2_IV, 8);
        h[0] ^= 0x01010000L ^ outLen;
        int off = 0, rem = in.length;
        long t = 0;
        while (rem > 128) {
            t += 128;
            b2Compress(h, in, off, t, false);
            off += 128; rem -= 128;
        }
        byte[] blk = new byte[128];
        if (rem > 0) System.arraycopy(in, off, blk, 0, rem);
        t += rem;
        b2Compress(h, blk, 0, t, true);
        byte[] out = new byte[outLen];
        for (int i = 0; i < outLen; i++) out[i] = (byte) ((h[i >>> 3] >>> (8 * (i & 7))) & 0xFF);
        return out;
    }

    private static void b2Compress(long[] h, byte[] blk, int off, long t, boolean last) {
        long[] v = new long[16], m = new long[16];
        System.arraycopy(h, 0, v, 0, 8);
        System.arraycopy(B2_IV, 0, v, 8, 8);
        v[12] ^= t;
        if (last) v[14] = ~v[14];
        for (int i = 0; i < 16; i++) {
            int j = off + i * 8;
            long w = 0;
            for (int b = 0; b < 8; b++) w |= ((long) (blk[j + b] & 0xFF)) << (8 * b);
            m[i] = w;
        }
        for (int r = 0; r < 12; r++) {
            int[] s = B2_SIGMA[r];
            b2G(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
            b2G(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
            b2G(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
            b2G(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
            b2G(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
            b2G(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
            b2G(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
            b2G(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
        }
        for (int i = 0; i < 8; i++) h[i] ^= v[i] ^ v[i + 8];
    }

    private static void b2G(long[] v, int a, int b, int c, int d, long x, long y) {
        v[a] += v[b] + x; v[d] = Long.rotateRight(v[d] ^ v[a], 32);
        v[c] += v[d];     v[b] = Long.rotateRight(v[b] ^ v[c], 24);
        v[a] += v[b] + y; v[d] = Long.rotateRight(v[d] ^ v[a], 16);
        v[c] += v[d];     v[b] = Long.rotateRight(v[b] ^ v[c], 63);
    }

    // ---- X25519 (TweetNaCl GF(2^255-19) Montgomery ladder)
    public static byte[] scalarMultBase(byte[] n) {
        byte[] p = new byte[32]; p[0] = 9;
        return scalarMult(n, p);
    }

    public static byte[] scalarMult(byte[] n, byte[] p) {
        byte[] z = Arrays.copyOf(n, 32);
        z[0] &= (byte) 248; z[31] &= 127; z[31] |= 64;
        long[] x = new long[80], a = new long[16], b = new long[16], c = new long[16],
               d = new long[16], e = new long[16], f = new long[16];
        unpack25519(x, p);
        for (int i = 0; i < 16; i++) { b[i] = x[i]; d[i] = a[i] = c[i] = 0; }
        a[0] = 1; d[0] = 1;
        for (int i = 254; i >= 0; --i) {
            int r = (z[i >>> 3] >>> (i & 7)) & 1;
            sel25519(a, b, r); sel25519(c, d, r);
            A(e, a, c); Z(a, a, c); A(c, b, d); Z(b, b, d);
            S(d, e); S(f, a); M(a, c, a); M(c, b, e);
            A(e, a, c); Z(a, a, c); S(b, a); Z(c, d, f);
            M(a, c, new long[]{0xdb41,1,0,0,0,0,0,0,0,0,0,0,0,0,0,0});
            A(a, a, d); M(c, c, a); M(a, d, f); M(d, b, x); S(b, e);
            sel25519(a, b, r); sel25519(c, d, r);
        }
        for (int i = 0; i < 16; i++) { x[i + 16] = a[i]; x[i + 32] = c[i]; x[i + 48] = b[i]; x[i + 64] = d[i]; }
        long[] inv = new long[16];
        inv25519(inv, x, 32);
        M(x, Arrays.copyOfRange(x, 16, 32), inv);
        byte[] out = new byte[32];
        pack25519(out, x);
        return out;
    }

    private static void unpack25519(long[] o, byte[] n) {
        for (int i = 0; i < 16; i++) o[i] = (n[2 * i] & 0xFF) + ((long) (n[2 * i + 1] & 0xFF) << 8);
        o[15] &= 0x7fff;
    }
    private static void car25519(long[] o) {
        for (int i = 0; i < 16; i++) {
            o[i] += 1L << 16;
            long c = o[i] >> 16;
            o[(i + 1) * (i < 15 ? 1 : 0)] += c - 1 + 37 * (c - 1) * (i == 15 ? 1 : 0);
            o[i] -= c << 16;
        }
    }
    private static void sel25519(long[] p, long[] q, int b) {
        long c = ~(b - 1L);
        for (int i = 0; i < 16; i++) { long t = c & (p[i] ^ q[i]); p[i] ^= t; q[i] ^= t; }
    }
    private static void pack25519(byte[] o, long[] n) {
        long[] m = new long[16], t = new long[16];
        System.arraycopy(n, 0, t, 0, 16);
        car25519(t); car25519(t); car25519(t);
        for (int j = 0; j < 2; j++) {
            m[0] = t[0] - 0xffed;
            for (int i = 1; i < 15; i++) { m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1); m[i - 1] &= 0xffff; }
            m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
            int b = (int) ((m[15] >> 16) & 1);
            m[14] &= 0xffff;
            sel25519(t, m, 1 - b);
        }
        for (int i = 0; i < 16; i++) { o[2 * i] = (byte) (t[i] & 0xff); o[2 * i + 1] = (byte) (t[i] >> 8); }
    }
    private static void A(long[] o, long[] a, long[] b) { for (int i = 0; i < 16; i++) o[i] = a[i] + b[i]; }
    private static void Z(long[] o, long[] a, long[] b) { for (int i = 0; i < 16; i++) o[i] = a[i] - b[i]; }
    private static void M(long[] o, long[] a, long[] b) {
        long[] t = new long[31];
        for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) t[i + j] += a[i] * b[j];
        for (int i = 0; i < 15; i++) t[i] += 38 * t[i + 16];
        System.arraycopy(t, 0, o, 0, 16);
        car25519(o); car25519(o);
    }
    private static void S(long[] o, long[] a) { M(o, a, a); }
    private static void inv25519(long[] o, long[] src, int off) {
        long[] c = new long[16];
        System.arraycopy(src, off, c, 0, 16);
        for (int a = 253; a >= 0; a--) { S(c, c); if (a != 2 && a != 4) M(c, c, Arrays.copyOfRange(src, off, off + 16)); }
        System.arraycopy(c, 0, o, 0, 16);
    }

    // ---- HSalsa20 / XSalsa20-Poly1305
    private static int ld32(byte[] x, int i) { return (x[i] & 0xff) | ((x[i + 1] & 0xff) << 8) | ((x[i + 2] & 0xff) << 16) | ((x[i + 3] & 0xff) << 24); }
    private static void st32(byte[] x, int i, int u) { x[i] = (byte) u; x[i + 1] = (byte) (u >>> 8); x[i + 2] = (byte) (u >>> 16); x[i + 3] = (byte) (u >>> 24); }

    private static void core(byte[] out, byte[] in, byte[] k, boolean h) {
        int[] w = new int[16], x = new int[16], y = new int[16], t = new int[4];
        for (int i = 0; i < 4; i++) { x[5 * i] = SIGMA[i]; x[1 + i] = ld32(k, 4 * i); x[6 + i] = ld32(in, 4 * i); x[11 + i] = ld32(k, 16 + 4 * i); }
        System.arraycopy(x, 0, y, 0, 16);
        for (int i = 0; i < 20; i++) {
            for (int j = 0; j < 4; j++) {
                for (int m = 0; m < 4; m++) t[m] = x[(5 * j + 4 * m) & 15];
                t[1] ^= Integer.rotateLeft(t[0] + t[3], 7);
                t[2] ^= Integer.rotateLeft(t[1] + t[0], 9);
                t[3] ^= Integer.rotateLeft(t[2] + t[1], 13);
                t[0] ^= Integer.rotateLeft(t[3] + t[2], 18);
                for (int m = 0; m < 4; m++) w[4 * j + ((j + m) & 3)] = t[m];
            }
            System.arraycopy(w, 0, x, 0, 16);
        }
        if (h) {
            for (int i = 0; i < 16; i++) x[i] += y[i];
            for (int i = 0; i < 4; i++) {
                x[5 * i] -= SIGMA[i]; x[6 + i] -= ld32(in, 4 * i);
                st32(out, 4 * i, x[5 * i]); st32(out, 16 + 4 * i, x[6 + i]);
            }
        } else {
            for (int i = 0; i < 16; i++) st32(out, 4 * i, x[i] + y[i]);
        }
    }

    public static byte[] hsalsa20(byte[] in16, byte[] k32) {
        byte[] out = new byte[32];
        core(out, in16, k32, true);
        return out;
    }

    public static byte[] secretBox(byte[] msg, byte[] nonce24, byte[] k32) {
        byte[] sub = hsalsa20(Arrays.copyOfRange(nonce24, 0, 16), k32);
        byte[] sn = new byte[16];
        System.arraycopy(nonce24, 16, sn, 0, 8);
        byte[] z = new byte[64];
        core(z, sn, sub, false);
        byte[] polyKey = Arrays.copyOfRange(z, 0, 32);
        byte[] ct = new byte[msg.length];
        int rem = Math.min(32, msg.length);
        for (int i = 0; i < rem; i++) ct[i] = (byte) (msg[i] ^ z[32 + i]);
        int pos = rem;
        long blk = 1;
        while (pos < msg.length) {
            sn[8] = (byte) blk; sn[9] = (byte) (blk >>> 8); sn[10] = (byte) (blk >>> 16); sn[11] = (byte) (blk >>> 24);
            sn[12] = (byte) (blk >>> 32); sn[13] = (byte) (blk >>> 40); sn[14] = (byte) (blk >>> 48); sn[15] = (byte) (blk >>> 56);
            core(z, sn, sub, false);
            int take = Math.min(64, msg.length - pos);
            for (int i = 0; i < take; i++) ct[pos + i] = (byte) (msg[pos + i] ^ z[i]);
            pos += take; blk++;
        }
        byte[] mac = poly1305(ct, polyKey);
        byte[] out = new byte[16 + ct.length];
        System.arraycopy(mac, 0, out, 0, 16);
        System.arraycopy(ct, 0, out, 16, ct.length);
        return out;
    }

    public static byte[] poly1305(byte[] m, byte[] key32) {
        byte[] rb = Arrays.copyOfRange(key32, 0, 16);
        rb[3] &= 15; rb[7] &= 15; rb[11] &= 15; rb[15] &= 15;
        rb[4] &= (byte) 252; rb[8] &= (byte) 252; rb[12] &= (byte) 252;
        BigInteger r = leNum(rb, 0, 16);
        BigInteger s = leNum(key32, 16, 16);
        BigInteger p = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5));
        BigInteger a = BigInteger.ZERO;
        for (int i = 0; i < m.length; i += 16) {
            int len = Math.min(16, m.length - i);
            byte[] blk = new byte[len + 1];
            System.arraycopy(m, i, blk, 0, len);
            blk[len] = 1;
            a = a.add(leNum(blk, 0, len + 1)).multiply(r).mod(p);
        }
        a = a.add(s);
        byte[] out = new byte[16];
        byte[] be = a.toByteArray();
        for (int i = 0; i < 16; i++) {
            int bi = be.length - 1 - i;
            out[i] = bi >= 0 ? be[bi] : 0;
        }
        return out;
    }

    private static BigInteger leNum(byte[] b, int off, int len) {
        byte[] be = new byte[len + 1];
        for (int i = 0; i < len; i++) be[len - i] = b[off + i];
        return new BigInteger(be);
    }
}
