package dev.rewind.region;

import dev.rewind.world.Ev;

/** 칸 하나의 이력: 굳힌 값과, 그 뒤로 이 칸에 쓴 사건들 */
final class History {
    long base;
    final EvList w = new EvList();

    long before(int t, long id) {
        int n = w.n;
        if (n == 0) return base;
        Ev last = w.a[n - 1];
        if (Ev.cmp(last.t, last.id, t, id) < 0) return last.val; // 대부분은 맨 끝을 읽는다
        int i = w.from(t, id);
        return i == 0 ? base : w.a[i - 1].val;
    }

    long after(int t, long id) {
        int i = w.after(t, id);
        return i == 0 ? base : w.a[i - 1].val;
    }

    void fold(int t) {
        base = after(t, Long.MAX_VALUE);
        w.dropThrough(t);
    }
}
