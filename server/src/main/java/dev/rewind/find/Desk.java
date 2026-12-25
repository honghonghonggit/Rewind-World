package dev.rewind.find;

import dev.rewind.node.Meta;
import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 찾기 요청을 받아 하나씩 처리하는 곳. 서버들과 따로, 고친 기록만 가지고 세계 하나를 통째로 갖고 있다.
 * 여기 있는 것은 언제든 기록에서 다시 만들 수 있으므로 꺼져도 잃는 것이 없다.
 */
public final class Desk {
    /** 찾기를 시작하는 순간의 기록과 시간. past는 굳힌 과거까지 돌린 세계 */
    public record Moment(int tick, long version, int discard, int horizon, Collection<Meta.Edit> live, Collection<Meta.Edit> old, Reference past) {}

    public enum State { WAITING, SEARCHING, DONE, FAILED }

    public static final class Job {
        public final long id;
        public final Wish wish;
        public volatile State state = State.WAITING;
        public volatile Finder.Search search;
        public volatile Moment at;
        public volatile long asked = System.nanoTime();
        private volatile boolean stop;
        Job(long id, Wish wish) { this.id = id; this.wish = wish; }
        public void stop() { stop = true; var s = search; if (s != null) s.end(); }
        /** 화면이 닫혀 아무도 묻지 않으면 그만둔다. */
        boolean left() { return stop || System.nanoTime() - asked > 4_000_000_000L; }
    }

    public static final int SEARCH_MS = 8000;
    private static final int WAITERS = 4;

    private final Rules rules;
    private final Callable<Moment> now;
    private final Map<Long, Job> jobs = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final ExecutorService one = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "find"); t.setDaemon(true); return t; });
    /** 서버들이 쓸 코어를 남긴다. 다 써 버리면 살아 있는 서버가 죽은 것으로 보인다. */
    private final int threads = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));

    Region world;
    private final Map<Long, Meta.Edit> has = new HashMap<>();

    public Desk(Rules rules, Callable<Moment> now) { this.rules = rules; this.now = now; }

    /** 기다리는 사람이 너무 많으면 null */
    public synchronized Job ask(Wish wish) {
        jobs.values().removeIf(j -> j.left() && j.state != State.SEARCHING);
        if (jobs.values().stream().filter(j -> j.state == State.WAITING || j.state == State.SEARCHING).count() >= WAITERS) return null;
        Job j = new Job(ids.incrementAndGet(), wish);
        jobs.put(j.id, j);
        one.submit(() -> {
            try { run(j); } catch (Throwable e) {
                e.printStackTrace();
                j.state = State.FAILED;
                world = null; // 반쯤 고친 세계를 다시 쓰지 않는다
            }
        });
        return j;
    }

    public Job job(long id) { Job j = jobs.get(id); if (j != null) j.asked = System.nanoTime(); return j; }

    private void run(Job j) throws Exception {
        if (j.left()) { j.state = State.FAILED; return; }
        Moment m = now.call();
        if (m == null) { j.state = State.FAILED; return; }
        follow(m);
        if (!possible(j.wish, m.tick)) { j.state = State.FAILED; return; }
        Finder f = new Finder(world, rules, m.tick, m.horizon + 2 * Rules.DAY); // 고르는 동안에도 과거가 굳으므로 이틀을 비워 둔다
        Finder.Search s = f.new Search(j.wish, Finder.Pick.BACKWARD, Finder.Way.NARROW_FIRST);
        j.at = m;
        j.search = s;
        j.state = State.SEARCHING;
        long end = System.nanoTime() + SEARCH_MS * 1_000_000L, seed = System.nanoTime();
        List<Thread> ts = new ArrayList<>();
        Throwable[] broke = {null};
        for (int i = 0; i < threads; i++) {
            long mine = seed + i;
            ts.add(Thread.ofPlatform().daemon().name("find-" + i).priority(Thread.MIN_PRIORITY).start(() -> { try { s.work(mine, end, Integer.MAX_VALUE); } catch (Throwable e) { broke[0] = e; s.end(); } }));
        }
        for (Thread t : ts) while (!t.join(java.time.Duration.ofMillis(200))) if (j.left()) s.end();
        if (broke[0] != null) throw new IllegalStateException(broke[0]);
        j.state = State.DONE;
    }

    /** 갖고 있던 세계에 그사이의 수정과 시간을 이어 붙인다. */
    void follow(Moment m) {
        Map<Long, Meta.Edit> want = new HashMap<>();
        for (Meta.Edit e : m.old) want.put(e.index(), e);
        for (Meta.Edit e : m.live) want.put(e.index(), e);
        if (world != null && (world.base > m.discard || has.values().stream().anyMatch(e -> e.tick() <= world.base && !want.containsKey(e.index())))) world = null;
        if (world == null) {
            List<Ev> events = new ArrayList<>();
            // 구역은 사건에 표시를 남기므로 함께 쓰지 않고 새로 만든다
            for (Ev e : m.past.queue) events.add(new Ev(e.t, e.id, e.pos, e.type, e.st, e.st2, e.fromT, e.fromPos));
            Region.Image im = new Region.Image(0, m.past.tick, tilesOf(m.past), events);
            world = new Region(rules, 0, rules.map.size, null);
            world.restore(im);
            has.clear();
            for (Meta.Edit e : m.old) if (e.tick() <= world.base) has.put(e.index(), e);
        }
        for (Meta.Edit e : List.copyOf(has.values())) if (!want.containsKey(e.index())) {
            for (Ev v : Meta.eventsOf(e)) world.withdraw(v, -2);
            has.remove(e.index());
        }
        for (Meta.Edit e : want.values()) if (has.put(e.index(), e) == null) for (Ev v : Meta.eventsOf(e)) world.arrive(v, -2);
        world.run(m.tick, Integer.MAX_VALUE);
        if (m.discard > world.base) world.fold(m.discard);
    }

    private static List<long[]> tilesOf(Reference r) {
        List<long[]> l = new ArrayList<>();
        for (int p = 0; p < r.tiles.length; p++) if (r.tiles[p] != 0) l.add(new long[]{p, r.tiles[p]});
        return l;
    }

    private boolean possible(Wish w, int t) {
        int k = Tile.kind(world.tileAfter(w.pos(), t));
        return switch (w.kind()) {
            case Wish.NO_HOUSE -> k == Tile.HOUSE;
            case Wish.HOUSE -> k != Tile.HOUSE && rules.map.grass(w.pos()) && !rules.map.reserved(w.pos());
            default -> k == Tile.CENTER;
        };
    }
}
