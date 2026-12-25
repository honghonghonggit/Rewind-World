package dev.rewind.lab;

import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.util.ArrayDeque;
import java.util.List;

/** 구역 여러 개를 한 프로그램 안에서 소식 줄로 이어 돌린다. 서버 없이 엔진만 시험하고 잴 때 쓴다. */
public final class Mesh {
    public final Region[] regions;
    private final ArrayDeque<Runnable>[] inbox;
    public final Rules rules;
    private final int size;

    public Mesh(Rules rules, int regionSize) { this(rules, regionSize, null); }

    /** images가 있으면 그 그림에서 시작한다. */
    @SuppressWarnings("unchecked")
    public Mesh(Rules rules, int regionSize, Region.Image[] images) {
        this.rules = rules;
        this.size = regionSize;
        int g = rules.map.size / regionSize;
        regions = new Region[g * g];
        inbox = new ArrayDeque[g * g];
        for (int i = 0; i < regions.length; i++) {
            int from = i;
            inbox[i] = new ArrayDeque<>();
            regions[i] = new Region(rules, i, regionSize, new Region.Port() {
                public void event(int to, Ev e, boolean add) {
                    int via = regions[to].slotOf(from);
                    Ev c = new Ev(e.t, e.id, e.pos, e.type, e.st, e.st2, e.fromT, e.fromPos);
                    c.cause = e.cause;
                    inbox[to].add(add ? () -> regions[to].arrive(c, via) : () -> regions[to].withdraw(c, via));
                }
                public void tile(int to, int pos, int t, long id, long val, boolean present, Ev.Cause why) {
                    inbox[to].add(() -> regions[to].neighborTile(pos, t, id, val, present, why));
                }
            });
            regions[i].restore(images == null ? Region.genesis(rules, i, regionSize) : images[i]);
        }
        for (Region a : regions) for (int d = 0; d < 8; d++) if (a.neighbor(d) >= 0) regions[a.neighbor(d)].adopt(a.index, a.feedFor(a.neighbor(d)));
    }

    public Region.Image[] images(int h) {
        Region.Image[] a = new Region.Image[regions.length];
        for (int i = 0; i < a.length; i++) a[i] = regions[i].image(h);
        return a;
    }

    public void command(Ev e) { regions[Region.regionOf(e.pos, rules.map.size, size)].arrive(e, -2); }
    public void cancel(Ev e) { regions[Region.regionOf(e.pos, rules.map.size, size)].withdraw(e, -2); }

    /**
     * 가장 늦은 구역보다 ahead틱 넘게 앞서가지 않으면서 끝까지 돌린다.
     * 너무 앞서가면 옆 구역의 고친 소식이 올 때마다 같은 사건을 또 실행하게 된다.
     */
    public void run(int now, int ahead) {
        while (true) {
            int low = Integer.MAX_VALUE;
            for (int i = 0; i < regions.length; i++) {
                for (Runnable r; (r = inbox[i].poll()) != null; ) r.run();
                low = Math.min(low, regions[i].pending());
            }
            if (low > now) return;
            for (Region r : regions) r.run(Math.min(now, low + ahead), Integer.MAX_VALUE);
        }
    }

    public long digest(int t) { long d = 0; for (Region r : regions) d += r.digest(t); return d; }
    public long work() { long n = 0; for (Region r : regions) n += r.fresh + r.redone + r.undone; return n; }
}
