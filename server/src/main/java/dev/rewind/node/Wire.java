package dev.rewind.node;

import dev.rewind.net.Buf;
import dev.rewind.region.Region;
import dev.rewind.world.Ev;

import java.util.ArrayList;
import java.util.List;

/** 사건과 그림을 바이트로 바꾸는 법 */
final class Wire {
    private Wire() {}

    static void ev(Buf b, Ev e) {
        b.u8(e.type | (e.cause != null ? 16 : 0)).num(e.t).i64(e.id).num(e.pos).num(e.st).num(e.st2).num(e.fromT).num(e.fromPos);
        if (e.cause != null) b.num(e.cause.t()).i64(e.cause.id()).num(e.cause.pos());
    }

    static Ev ev(Buf b) {
        int k = b.u8();
        Ev e = new Ev(b.i32(), b.i64(), b.i32(), (byte) (k & 15), b.num(), b.i32(), b.i32(), b.i32());
        if (k > 15) e.cause = new Ev.Cause(b.i32(), b.i64(), b.i32());
        return e;
    }

    static void image(Buf b, Region.Image im) {
        b.num(im.region()).num(im.tick()).num(im.tiles().size());
        for (long[] t : im.tiles()) b.num(t[0]).i64(t[1]);
        b.num(im.events().size());
        for (Ev e : im.events()) ev(b, e);
    }

    static Region.Image image(Buf b) {
        int r = b.i32(), h = b.i32();
        List<long[]> ts = new ArrayList<>();
        for (int n = b.i32(); n-- > 0; ) ts.add(new long[]{b.num(), b.i64()});
        List<Ev> es = new ArrayList<>();
        for (int n = b.i32(); n-- > 0; ) es.add(ev(b));
        return new Region.Image(r, h, ts, es);
    }

    static void feed(Buf b, Region.Feed f) {
        b.num(f.base()).num(f.events().size());
        for (Ev e : f.events()) ev(b, e);
        b.num(f.bases().size());
        for (long[] t : f.bases()) b.num(t[0]).i64(t[1]);
        b.num(f.versions().size());
        for (long[] t : f.versions()) b.num(t[0]).num(t[1]).i64(t[2]).i64(t[3]);
    }

    static Region.Feed feed(Buf b) {
        int base = b.i32();
        List<Ev> es = new ArrayList<>();
        for (int n = b.i32(); n-- > 0; ) es.add(ev(b));
        List<long[]> bs = new ArrayList<>(), vs = new ArrayList<>();
        for (int n = b.i32(); n-- > 0; ) bs.add(new long[]{b.num(), b.i64()});
        for (int n = b.i32(); n-- > 0; ) vs.add(new long[]{b.num(), b.num(), b.i64(), b.i64()});
        return new Region.Feed(base, es, bs, vs);
    }
}
