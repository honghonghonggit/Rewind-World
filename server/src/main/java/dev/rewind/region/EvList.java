package dev.rewind.region;

import dev.rewind.world.Ev;

import java.util.Arrays;

/** (틱, 행위자) 순서로 정렬된 사건 배열. 거의 항상 끝에 붙고 가끔 중간에 끼므로 배열이 트리보다 빠르고 작다. */
final class EvList {
    private static final Ev[] NONE = {};
    Ev[] a = NONE;
    int n;

    /** (t, id)보다 뒤인 첫 자리. id를 Long.MAX_VALUE로 주면 틱 t가 끝난 자리 */
    int after(int t, long id) {
        int lo = 0, hi = n;
        while (lo < hi) {
            int m = lo + hi >>> 1;
            if (Ev.cmp(a[m].t, a[m].id, t, id) <= 0) lo = m + 1; else hi = m;
        }
        return lo;
    }

    /** (t, id)보다 앞이 아닌 첫 자리 */
    int from(int t, long id) {
        int lo = 0, hi = n;
        while (lo < hi) {
            int m = lo + hi >>> 1;
            if (Ev.cmp(a[m].t, a[m].id, t, id) < 0) lo = m + 1; else hi = m;
        }
        return lo;
    }

    void add(Ev e) {
        int i = n == 0 || Ev.cmp(a[n - 1].t, a[n - 1].id, e.t, e.id) <= 0 ? n : after(e.t, e.id);
        if (n == a.length) a = Arrays.copyOf(a, Math.max(2, n + (n >> 1) + 1));
        System.arraycopy(a, i, a, i + 1, n - i);
        a[i] = e;
        n++;
    }

    /** 같은 열쇠가 여럿일 수 있어(소식이 엇갈리는 동안) 물건 자체로 찾는다. */
    int indexOf(Ev e) {
        for (int i = from(e.t, e.id); i < n && a[i].t == e.t && a[i].id == e.id; i++) if (a[i] == e) return i;
        return -1;
    }

    void remove(Ev e) {
        int i = indexOf(e);
        if (i < 0) throw new IllegalStateException("없는 사건을 지우려 함: " + e);
        removeAt(i);
    }

    void removeAt(int i) {
        System.arraycopy(a, i + 1, a, i, n - i - 1);
        a[--n] = null;
    }

    /** 내용이 같은 살아 있는 사건. 같은 행위자의 옛 도착과 새 도착이 잠시 함께 있을 수 있어 내용까지 본다. */
    Ev find(Ev e, int via) {
        for (int i = from(e.t, e.id); i < n && a[i].t == e.t && a[i].id == e.id; i++) if (a[i].via == via && !a[i].dead && a[i].same(e)) return a[i];
        return null;
    }

    /** 틱 t까지(포함) 버린다. */
    void dropThrough(int t) {
        int k = after(t, Long.MAX_VALUE);
        if (k == 0) return;
        a = Arrays.copyOfRange(a, k, Math.max(n, k + 2));
        n -= k;
    }
}
