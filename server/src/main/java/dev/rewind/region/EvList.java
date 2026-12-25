package dev.rewind.region;

import dev.rewind.world.Ev;

import java.util.Arrays;

/**
 * (틱, 행위자) 순서로 정렬된 사건 배열. 거의 항상 끝에 붙고 가끔 중간에 끼므로 배열이 트리보다 빠르고 작다.
 * 틱과 칸은 따로 한 번 더 적어 둔다. 찾을 때 대부분의 사건은 이 둘만 보고 거르는데, 사건 물건을 하나씩 열어 보면 메모리를 기다리느라 몇 배 느리다.
 */
final class EvList {
    private static final Ev[] NONE = {};
    private static final int[] ZERO = {};
    Ev[] a = NONE;
    int[] t = ZERO, pos = ZERO;
    int n;

    /** (t, id)보다 뒤인 첫 자리. id를 Long.MAX_VALUE로 주면 틱 t가 끝난 자리 */
    int after(int at, long id) {
        int lo = 0, hi = n;
        while (lo < hi) {
            int m = lo + hi >>> 1, k = t[m];
            if (k < at || k == at && a[m].id <= id) lo = m + 1; else hi = m;
        }
        return lo;
    }

    /** (t, id)보다 앞이 아닌 첫 자리 */
    int from(int at, long id) {
        int lo = 0, hi = n;
        while (lo < hi) {
            int m = lo + hi >>> 1, k = t[m];
            if (k < at || k == at && a[m].id < id) lo = m + 1; else hi = m;
        }
        return lo;
    }

    void add(Ev e) {
        int i = n == 0 || t[n - 1] < e.t || t[n - 1] == e.t && a[n - 1].id <= e.id ? n : after(e.t, e.id);
        if (n == a.length) {
            int cap = Math.max(2, n + (n >> 1) + 1);
            a = Arrays.copyOf(a, cap);
            t = Arrays.copyOf(t, cap);
            pos = Arrays.copyOf(pos, cap);
        }
        if (i < n) {
            System.arraycopy(a, i, a, i + 1, n - i);
            System.arraycopy(t, i, t, i + 1, n - i);
            System.arraycopy(pos, i, pos, i + 1, n - i);
        }
        put(i, e);
        n++;
    }

    void put(int i, Ev e) { a[i] = e; t[i] = e.t; pos[i] = e.pos; }

    /** 같은 열쇠가 여럿일 수 있어(소식이 엇갈리는 동안) 물건 자체로 찾는다. */
    int indexOf(Ev e) {
        for (int i = from(e.t, e.id); i < n && t[i] == e.t && a[i].id == e.id; i++) if (a[i] == e) return i;
        return -1;
    }

    void remove(Ev e) {
        int i = indexOf(e);
        if (i < 0) throw new IllegalStateException("없는 사건을 지우려 함: " + e);
        removeAt(i);
    }

    void removeAt(int i) {
        System.arraycopy(a, i + 1, a, i, n - i - 1);
        System.arraycopy(t, i + 1, t, i, n - i - 1);
        System.arraycopy(pos, i + 1, pos, i, n - i - 1);
        a[--n] = null;
    }

    /** 내용이 같은 살아 있는 사건. 같은 행위자의 옛 도착과 새 도착이 잠시 함께 있을 수 있어 내용까지 본다. */
    Ev find(Ev e, int via) {
        for (int i = from(e.t, e.id); i < n && t[i] == e.t && a[i].id == e.id; i++) if (a[i].via == via && !a[i].dead && a[i].same(e)) return a[i];
        return null;
    }

    /** 틱 h까지(포함) 버린다. */
    void dropThrough(int h) {
        int k = after(h, Long.MAX_VALUE);
        if (k == 0) return;
        int end = Math.max(n, k + 2);
        a = Arrays.copyOfRange(a, k, end);
        t = Arrays.copyOfRange(t, k, end);
        pos = Arrays.copyOfRange(pos, k, end);
        n -= k;
    }
}
