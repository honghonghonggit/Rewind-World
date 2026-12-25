package dev.rewind.node;

import dev.rewind.net.Buf;

import java.util.*;

/**
 * 구역들의 보고를 모아 "어느 틱까지 계산이 끝났나"를 정한다.
 * 보고는 서로 다른 순간에 만들어졌으므로, 보고 사이에 떠 있는 소식을 빠뜨리지 않는 것이 핵심이다.
 */
final class Settle {
    private Settle() {}

    record Src(int region, int server, long session, long recv, boolean synced) {}
    /** late: 아직 받았다는 답이 없는 (번호, 가장 이른 틱) */
    record Sub(int server, int region, long session, long sent, List<long[]> late) {}
    record Report(int server, int region, long uid, long round, long version, boolean loaded, int pending, List<Src> srcs, List<Sub> subs) {
        void write(Buf b) {
            b.num(server).num(region).i64(uid).num(version).bool(loaded).num(pending).num(srcs.size());
            for (Src s : srcs) b.num(s.region).num(s.server).i64(s.session).num(s.recv).bool(s.synced);
            b.num(subs.size());
            for (Sub s : subs) {
                b.num(s.server).num(s.region).i64(s.session).num(s.sent).num(s.late.size());
                for (long[] l : s.late) b.num(l[0]).num(l[1]);
            }
        }
        static Report read(Buf b, long round) {
            int server = b.i32(), region = b.i32();
            long uid = b.i64(), version = b.num();
            boolean loaded = b.bool();
            int pending = b.i32();
            List<Src> srcs = new ArrayList<>();
            for (int n = b.i32(); n-- > 0; ) srcs.add(new Src(b.i32(), b.i32(), b.i64(), b.num(), b.bool()));
            List<Sub> subs = new ArrayList<>();
            for (int n = b.i32(); n-- > 0; ) {
                int s = b.i32(), r = b.i32();
                long ses = b.i64(), sent = b.num();
                List<long[]> late = new ArrayList<>();
                for (int k = b.i32(); k-- > 0; ) late.add(new long[]{b.num(), b.num()});
                subs.add(new Sub(s, r, ses, sent, late));
            }
            return new Report(server, region, uid, round, version, loaded, pending, srcs, subs);
        }
        long key() { return key(server, region); }
        static long key(int server, int region) { return (long) server << 32 | region; }
    }

    /** tick까지 끝났고, 그 답을 가진 구역들이 hosts다. */
    record Result(int tick, long version, List<Report> hosts) {}

    /** 시험에서만 끈다: 떠 있는 소식을 세지 않는다. */
    static boolean countInFlight = true;

    /**
     * 구역마다 하나 이상이 남는 한에서 가장 늦은 서버를 빼 가며 가장 큰 틱을 찾는다.
     * 다만 slack틱 안쪽의 차이는 봐준다. 늘 한 틱 늦는 서버를 뺐다가는 그 서버는 영영 확인받지 못한다.
     * touched: 판 번호 -> 그 수정의 틱. 어떤 구역은 반영했고 어떤 구역은 아직인 수정이 있으면 그 틱 앞까지만 확정이다.
     */
    static Result best(Collection<Report> all, int regions, SortedMap<Long, Integer> touched, int slack, boolean everyone) {
        Map<Long, Report> in = new HashMap<>();
        for (Report r : all) if (r.loaded) in.put(r.key(), r);
        if (everyone && in.size() < all.size()) return null;
        Map<Long, Integer> bound = new HashMap<>();
        for (Report r : in.values()) bound.put(r.key(), bound(r, in));
        List<Result> found = new ArrayList<>();
        while (true) {
            // 소식을 주는 쪽이 빠졌거나 소식 줄을 확인할 수 없는 구역은 믿지 않는다
            for (boolean cut = true; cut; ) {
                cut = false;
                for (Iterator<Report> it = in.values().iterator(); it.hasNext(); ) {
                    Report r = it.next();
                    boolean ok = bound.get(r.key()) >= 0;
                    for (Src s : r.srcs) ok &= in.containsKey(Report.key(s.server, s.region));
                    if (!ok) { it.remove(); cut = true; if (everyone) return null; }
                }
            }
            BitSet cover = new BitSet();
            for (Report r : in.values()) cover.set(r.region);
            if (cover.cardinality() < regions) break;
            long lo = Long.MAX_VALUE, hi = 0;
            int tick = Integer.MAX_VALUE;
            for (Report r : in.values()) { lo = Math.min(lo, r.version); hi = Math.max(hi, r.version); tick = Math.min(tick, bound.get(r.key()) - 1); }
            for (int t : touched.subMap(lo + 1, hi + 1).values()) tick = Math.min(tick, t - 1);
            Result now = new Result(tick, lo, new ArrayList<>(in.values()));
            if (everyone) return now;
            found.add(now);
            // 판이 뒤처진 구역, 그다음 계산이 뒤처진 구역 순으로 하나 뺀다
            Report worst = null;
            for (Report r : in.values()) if (worst == null || r.version < worst.version || r.version == worst.version && bound.get(r.key()) < bound.get(worst.key())) worst = r;
            in.remove(worst.key());
        }
        Result best = null;
        for (Result x : found) if (best == null || x.version > best.version || x.version == best.version && x.tick > best.tick) best = x;
        // 서버를 많이 남긴 것부터 담겨 있다
        for (Result x : found) if (x.version == best.version && x.tick >= best.tick - slack) return x;
        return null;
    }

    /** 이 구역이 앞으로 바꿀 수 있는 가장 이른 틱. 알 수 없으면 -1 */
    private static int bound(Report r, Map<Long, Report> in) {
        long low = r.pending;
        for (Src s : r.srcs) {
            if (!s.synced) return -1;
            Report from = in.get(Report.key(s.server, s.region));
            if (from == null) return -1;
            Sub mine = null;
            for (Sub u : from.subs) if (u.server == r.server && u.region == r.region && u.session == s.session) mine = u;
            if (mine == null) return -1;
            if (!countInFlight) continue;
            long next = s.recv + 1;
            if (mine.sent < next) continue;
            for (long[] l : mine.late) if (l[0] >= next) { if (l[0] == next) next++; low = Math.min(low, l[1]); }
            if (next <= mine.sent) return -1; // 이미 답을 받아 목록에서 지운 것인데, 그 뒤의 보고가 아직 안 왔다
        }
        return (int) low;
    }
}
