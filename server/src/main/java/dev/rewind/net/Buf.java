package dev.rewind.net;

import java.util.Arrays;

/** 서버끼리, 디스크에, 화면으로 보내는 모든 바이트를 쓰고 읽는 도구 */
public final class Buf {
    public byte[] a;
    public int n, r;

    public Buf() { a = new byte[64]; }
    public Buf(byte[] b) { a = b; n = b.length; }

    private void need(int k) { if (n + k > a.length) a = Arrays.copyOf(a, Math.max(a.length * 2, n + k)); }

    public Buf u8(int v) { need(1); a[n++] = (byte) v; return this; }
    public Buf bool(boolean v) { return u8(v ? 1 : 0); }
    /** 작은 수일수록 짧게 쓴다. 음수는 -1만 쓸 수 있다. */
    public Buf num(long v) {
        v++;
        if (v < 0) throw new IllegalArgumentException("음수: " + (v - 1));
        while (v >= 128) { u8((int) (v & 127) | 128); v >>>= 7; }
        return u8((int) v);
    }
    public Buf i64(long v) { need(8); for (int i = 0; i < 8; i++) a[n++] = (byte) (v >>> i * 8); return this; }
    public Buf bytes(byte[] b) { num(b.length); return raw(b, 0, b.length); }
    public Buf bytes(Buf b) { num(b.n); return raw(b.a, 0, b.n); }
    public Buf raw(byte[] b, int off, int len) { need(len); System.arraycopy(b, off, a, n, len); n += len; return this; }
    public Buf str(String s) { return bytes(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

    public int u8() { if (r >= n) throw new IndexOutOfBoundsException("글이 끊김"); return a[r++] & 255; }
    public boolean bool() { return u8() != 0; }
    public long num() {
        long v = 0;
        for (int s = 0; ; s += 7) {
            int b = u8();
            v |= (long) (b & 127) << s;
            if (b < 128) return v - 1;
        }
    }
    public int i32() { return (int) num(); }
    public long i64() { if (r + 8 > n) throw new IndexOutOfBoundsException("글이 끊김"); long v = 0; for (int i = 0; i < 8; i++) v |= (a[r++] & 255L) << i * 8; return v; }
    public byte[] bytes() {
        int len = i32();
        if (len < 0 || r + len > n) throw new IndexOutOfBoundsException("글이 끊김");
        byte[] b = Arrays.copyOfRange(a, r, r + len);
        r += len;
        return b;
    }
    public String str() { return new String(bytes(), java.nio.charset.StandardCharsets.UTF_8); }
    public byte[] done() { return Arrays.copyOf(a, n); }
}
