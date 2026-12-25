package dev.rewind.node;

import dev.rewind.net.Buf;
import dev.rewind.region.Region;
import dev.rewind.world.Ev;

/** 화면이 구역에 묻는 것에 답한다. 모두 이력을 읽기만 한다. */
final class View {
    private View() {}

    static byte[] answer(Region r, int region, long version, boolean sure, Buf ask) {
        return switch (ask.u8()) {
            case 0 -> span(r, region, version, sure, ask.i32(), ask.i32(), ask.bool(), ask.bool());
            case 1 -> why(r, ask.i32(), ask.i32());
            case 2 -> trace(r, ask.i32(), ask.i64(), ask.i32());
            default -> null;
        };
    }

    /** (t1, t2] 사이에 일어난 일. whole이면 t1 순간의 칸 전체, people이면 길 위의 행위자도 */
    private static byte[] span(Region r, int region, long version, boolean sure, int t1, int t2, boolean whole, boolean people) {
        if (t1 < r.base) return null;
        // 세계 전체를 묻는 것은 비교하려는 것이다. 막 이어받아 아직 확인받지 못했거나 계산이 덜 끝난 구역은 답하지 않고 다시 묻게 한다
        if (whole && (!sure || r.pending() <= t2)) return null;
        Buf b = new Buf().num(region).num(version).num(t1).num(t2).bool(whole);
        if (whole) {
            Buf q = new Buf();
            int[] n = {0};
            int world = r.size * r.grid;
            for (int y = r.y0; y < r.y0 + r.size; y++) for (int x = r.x0; x < r.x0 + r.size; x++) {
                long v = r.tileAfter(y * world + x, t1);
                if (v != 0) { q.num(y * world + x).i64(v); n[0]++; }
            }
            b.num(n[0]).raw(q.a, 0, q.n);
        }
        Buf c = new Buf(), e = new Buf();
        int[] n = {0, 0};
        r.changes(t1, t2, (pos, t, v) -> { c.num(pos).num(t).i64(v); n[0]++; });
        b.num(n[0]).raw(c.a, 0, c.n);
        if (people) r.trips(t1, t2, v -> { e.i64(v.id).u8(v.type).i64(v.st).num(v.st2).num(v.fromT).num(v.fromPos).num(v.t).num(v.pos); n[1]++; });
        return b.num(n[1]).raw(e.a, 0, e.n).done();
    }

    /** 이 칸이 지금 이렇게 된 것은 어느 사건 때문인가. 과거 수정과 관계없으면 cause가 없다. */
    private static byte[] why(Region r, int pos, int tick) {
        Ev e = r.writerOf(pos, tick);
        return chain(r, e);
    }

    private static byte[] trace(Region r, int t, long id, int pos) {
        Ev e = r.lookup(t, id, pos);
        return chain(r, e);
    }

    /** 원인을 거슬러 올라가며 우리 구역 안에서 갈 수 있는 데까지 적는다. 끝에 다음에 물어볼 사건을 붙인다. */
    private static byte[] chain(Region r, Ev e) {
        Buf q = new Buf();
        int n = 0;
        while (e != null && n < 400) {
            q.u8(e.type).num(e.t).num(e.pos).i64(e.st).i64(e.id).bool(e.wrote).i64(e.val);
            n++;
            if (e.cause == null || !r.owns(e.cause.pos())) break;
            e = r.lookup(e.cause.t(), e.cause.id(), e.cause.pos());
        }
        Buf b = new Buf().num(n).raw(q.a, 0, q.n).bool(e != null && e.cause != null);
        if (e != null && e.cause != null) b.num(e.cause.t()).i64(e.cause.id()).num(e.cause.pos());
        return b.done();
    }
}
