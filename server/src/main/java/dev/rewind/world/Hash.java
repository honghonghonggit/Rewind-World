package dev.rewind.world;

/** 난수 대신 쓰는 섞기 함수. 같은 값을 넣으면 어느 서버에서든 같은 결과가 나온다. */
public final class Hash {
    private Hash() {}

    public static long mix(long x) {
        x ^= x >>> 33;
        x *= 0xff51afd7ed558ccdL;
        x ^= x >>> 33;
        x *= 0xc4ceb9fe1a85ec53L;
        return x ^ (x >>> 33);
    }

    public static long of(long a, long b, long c) {
        return mix(mix(mix(a + 0x9e3779b97f4a7c15L) + b) + c);
    }

    /** 0 이상 n 미만 */
    public static int mod(long h, int n) {
        return (int) ((h >>> 1) % n);
    }
}
