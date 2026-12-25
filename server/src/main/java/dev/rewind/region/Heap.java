package dev.rewind.region;

import dev.rewind.world.Ev;

import java.util.Arrays;

/** (틱, 행위자) 순서의 대기열. 순서를 정하는 값을 배열에 함께 두어 비교할 때 사건을 열어 보지 않는다. */
final class Heap {
    private Ev[] a = new Ev[64];
    private int[] t = new int[64];
    private long[] id = new long[64];
    private int n;

    boolean isEmpty() { return n == 0; }
    Ev peek() { return n == 0 ? null : a[0]; }
    int first() { return t[0]; }
    void clear() { Arrays.fill(a, 0, n, null); n = 0; }

    void add(Ev e) {
        if (n == a.length) { a = Arrays.copyOf(a, n * 2); t = Arrays.copyOf(t, n * 2); id = Arrays.copyOf(id, n * 2); }
        int i = n++;
        while (i > 0) {
            int p = i - 1 >> 2;
            if (t[p] < e.t || t[p] == e.t && id[p] <= e.id) break;
            a[i] = a[p]; t[i] = t[p]; id[i] = id[p];
            i = p;
        }
        a[i] = e; t[i] = e.t; id[i] = e.id;
    }

    Ev poll() {
        if (n == 0) return null;
        Ev top = a[0], e = a[--n];
        int et = t[n], i = 0;
        long eid = id[n];
        a[n] = null;
        if (n == 0) return top;
        while (true) {
            int c = i * 4 + 1;
            if (c >= n) break;
            int best = c;
            for (int k = c + 1; k < Math.min(c + 4, n); k++) if (t[k] < t[best] || t[k] == t[best] && id[k] < id[best]) best = k;
            if (et < t[best] || et == t[best] && eid <= id[best]) break;
            a[i] = a[best]; t[i] = t[best]; id[i] = id[best];
            i = best;
        }
        a[i] = e; t[i] = et; id[i] = eid;
        return top;
    }
}
