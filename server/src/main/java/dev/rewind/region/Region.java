package dev.rewind.region;

import dev.rewind.world.*;

import java.util.ArrayList;
import java.util.List;

/**
 * 구역 하나의 과거와 지금. 사건이 끼어들거나 빠지면 영향받은 사건만 다시 실행한다.
 * 세계가 앞으로 가는 것, 과거를 고치는 것, 옆 구역의 늦은 소식, 장애 복구가 모두 step() 하나로 처리된다.
 */
public final class Region implements Rules.View {
    private static final int CHUNK = 4, S = Rules.SIGHT;

    /** 옆 구역에 보내는 소식을 받는 곳 */
    public interface Port {
        void event(int toRegion, Ev e, boolean add);
        /** 칸 이력 한 줄. present가 false면 그 줄이 없어졌다는 뜻이고 why는 그것을 없앤 일 */
        void tile(int toRegion, int pos, int t, long id, long val, boolean present, Ev.Cause why);
    }

    public final int index, size, x0, y0, grid;
    private final int world, wide, chunks;
    private final Rules rules;
    private final Port port;
    private final History[] tiles;   // 우리 칸과 둘레 2칸
    private final EvList[] events;   // 4x4칸마다. 아직 실행 안 한 사건도 들어 있다
    private final EvList[] sent = new EvList[8]; // 옆 구역으로 보낸 사건. 다시 맞출 때 쓴다
    private final Heap todo = new Heap();
    private final Rules.Out out = new Rules.Out();

    /** 이 틱까지는 굳혀서 이력이 없다. */
    public int base;
    /** 실행 횟수. fresh: 처음 실행, redone: 다시 실행, undone: 없던 일로 함 */
    public long fresh, redone, undone;
    private Ev cur;
    private int reach;

    public Region(Rules rules, int index, int size, Port port) {
        this.rules = rules;
        this.world = rules.map.size;
        this.index = index;
        this.size = size;
        this.port = port;
        grid = world / size;
        x0 = index % grid * size;
        y0 = index / grid * size;
        wide = size + 2 * S;
        chunks = size / CHUNK;
        tiles = new History[wide * wide];
        for (int i = 0; i < tiles.length; i++) tiles[i] = new History();
        events = new EvList[chunks * chunks];
        for (int i = 0; i < events.length; i++) events[i] = new EvList();
        for (int i = 0; i < 8; i++) sent[i] = new EvList();
    }

    // ---------- 자리 계산 ----------
    public boolean owns(int pos) {
        int x = pos % world - x0, y = pos / world - y0;
        return x >= 0 && y >= 0 && x < size && y < size;
    }

    public static int regionOf(int pos, int world, int size) {
        return pos / world / size * (world / size) + pos % world / size;
    }

    /** d번째 옆 구역의 번호. 세계 밖이면 -1 */
    public int neighbor(int d) {
        int gx = index % grid + Terrain.DX[d], gy = index / grid + Terrain.DY[d];
        return gx < 0 || gy < 0 || gx >= grid || gy >= grid ? -1 : gy * grid + gx;
    }

    /** 옆 구역의 자리(0~7). 옆이 아니면 -1 */
    public int slotOf(int region) {
        for (int d = 0; d < 8; d++) if (neighbor(d) == region) return d;
        return -1;
    }

    private History tileAt(int pos) {
        return tiles[(pos / world - y0 + S) * wide + pos % world - x0 + S];
    }

    private EvList chunkAt(int pos) {
        return events[(pos / world - y0) / CHUNK * chunks + (pos % world - x0) / CHUNK];
    }

    private boolean near(int pos, int d) {
        int n = neighbor(d);
        if (n < 0) return false;
        int nx = n % grid * size, ny = n / grid * size, x = pos % world, y = pos / world;
        return x >= nx - S && x < nx + size + S && y >= ny - S && y < ny + size + S;
    }

    private boolean border(int pos) {
        int x = pos % world - x0, y = pos / world - y0;
        return x < S || y < S || x >= size - S || y >= size - S;
    }

    @Override public long at(int dx, int dy) {
        int far = Math.max(Math.abs(dx), Math.abs(dy));
        if (far > reach) reach = far;
        int x = cur.pos % world + dx, y = cur.pos / world + dy;
        if (x < 0 || y < 0 || x >= world || y >= world) return Tile.ROCK;
        return tiles[(y - y0 + S) * wide + x - x0 + S].before(cur.t, cur.id);
    }

    // ---------- 밖에서 넣는 것 ----------
    /** 처음 상태나 저장된 그림에서 칸을 채운다. 사건을 넣기 전에만 부른다. */
    public void setBase(int pos, long v) { tileAt(pos).base = v; }

    public void insert(Ev e) {
        chunkAt(e.pos).add(e);
        push(e);
    }

    /** 저장된 그림에 있던, 옆 구역으로 가는 중인 사건 */
    public void restoreSent(Ev e) {
        sent[slotOf(regionOf(e.pos, world, size))].add(e);
    }

    /** via: 옆 구역의 자리, 또는 기록에서 온 것이면 -2 */
    public void arrive(Ev e, int via) {
        if (e.t <= base) return;
        e.via = (byte) via;
        insert(e);
    }

    public void withdraw(Ev what, int via) {
        if (what.t <= base) return;
        Ev e = chunkAt(what.pos).find(what, via);
        if (e == null) throw new IllegalStateException("없는 사건의 취소: " + what + " 자리 " + via);
        kill(e, what.cause);
    }

    public boolean knows(Ev what, int via) { return what.t <= base || chunkAt(what.pos).find(what, via) != null; }

    /** 옆 구역 칸의 이력 한 줄이 바뀌었다. */
    public void neighborTile(int pos, int t, long id, long val, boolean present, Ev.Cause why) {
        if (t <= base) return;
        History h = tileAt(pos);
        long old = h.after(t, id);
        int i = h.w.from(t, id);
        boolean has = i < h.w.n && h.w.a[i].t == t && h.w.a[i].id == id;
        if (present) {
            if (has) h.w.a[i].val = val;
            else {
                Ev p = new Ev(t, id, pos, Ev.COMMAND, 0, 0, t, pos);
                p.val = val;
                h.w.add(p);
            }
        } else if (has) h.w.removeAt(i);
        if (h.after(t, id) != old) touched(pos, h, t, id, present ? new Ev.Cause(t, id, pos) : why);
    }

    private void push(Ev e) {
        if (e.queued) return;
        e.queued = true;
        todo.add(e);
    }

    private void kill(Ev e, Ev.Cause why) {
        e.dead = true;
        if (why != null) e.cause = why;
        push(e);
    }

    // ---------- 실행 ----------
    /** 남은 일 중 가장 이른 틱. 앞으로 일어날 일도 포함한다. */
    public int pending() { return todo.isEmpty() ? Integer.MAX_VALUE : todo.first(); }

    /** now 틱까지 많아야 limit개를 처리한다. 다 끝났으면 true */
    public boolean run(int now, int limit) {
        while (limit-- > 0) {
            Ev e = todo.peek();
            if (e == null || e.t > now) return true;
            todo.poll();
            e.queued = false;
            step(e);
        }
        return pending() > now;
    }

    private void step(Ev e) {
        // 같은 행위자가 같은 칸에 도착하는 일이 취소되고 새로 생겼으면, 지난 결과를 물려받아 비교한다.
        // 이렇게 해야 잠시 달라졌던 주민이 원래 삶으로 돌아왔을 때 거기서 재계산이 멈춘다.
        for (Ev f; (f = todo.peek()) != null && f.t == e.t && f.id == e.id; ) {
            if (f.pos == e.pos && f.dead != e.dead) {
                Ev gone = f.dead ? f : e, live = f.dead ? e : f;
                if (gone.done && !live.done) {
                    todo.poll();
                    f.queued = false;
                    inherit(gone, live);
                    if (live == f && gone == e) e = live;
                    break;
                }
            }
            // 짝이 아니면 취소된 것부터 처리한다
            if (!f.dead || e.dead) break;
            todo.poll();
            f.queued = false;
            undo(f);
        }
        if (e.dead) undo(e); else execute(e);
    }

    private void inherit(Ev gone, Ev live) {
        live.done = true;
        live.wrote = gone.wrote;
        live.val = gone.val;
        live.reach = gone.reach;
        live.outs = gone.outs;
        if (gone.wrote) {
            EvList w = tileAt(gone.pos).w;
            w.put(w.indexOf(gone), live);
        }
        chunkAt(gone.pos).remove(gone);
        gone.done = false;
    }

    private void undo(Ev e) {
        chunkAt(e.pos).remove(e);
        if (!e.done) return;
        undone++;
        // 없어진 사건을 원인으로 적으면 나중에 거슬러 올라갈 때 거기서 끊긴다. 그래서 이 사건을 없앤 일을 대신 적는다
        Ev.Cause why = e.cause;
        if (e.wrote) change(e, false, 0, why);
        for (Ev o : e.outs) retract(o, why);
        e.outs = Ev.NONE;
        e.done = false;
    }

    private void execute(Ev e) {
        cur = e;
        reach = -1;
        rules.run(e, this, out);
        e.reach = (byte) reach;
        boolean again = e.done;
        e.done = true;
        if (again) redone++; else fresh++;
        Ev.Cause why = e.cause != null || e.type == Ev.COMMAND ? new Ev.Cause(e.t, e.id, e.pos) : null;
        if (out.wrote != e.wrote || out.wrote && out.val != e.val) change(e, out.wrote, out.val, why);
        List<Ev> now = out.evs;
        Ev[] old = e.outs;
        if (old.length == 0) {
            if (now.isEmpty()) return;
            e.outs = now.toArray(Ev.NONE);
            for (Ev o : e.outs) emit(o, why);
            return;
        }
        Ev[] next = now.toArray(Ev.NONE);
        for (Ev o : old) {
            boolean kept = false;
            for (int i = 0; i < next.length && !kept; i++) if (next[i].same(o)) { next[i] = o; kept = true; }
            if (!kept) retract(o, why);
        }
        for (Ev o : next) {
            boolean had = false;
            for (Ev p : old) had |= p == o;
            if (!had) emit(o, why);
        }
        e.outs = next;
    }

    private void emit(Ev o, Ev.Cause why) {
        o.cause = why;
        if (owns(o.pos)) { insert(o); return; }
        int to = regionOf(o.pos, world, size), slot = slotOf(to);
        if (slot < 0) throw new IllegalStateException("옆 구역보다 멀리 감: " + o);
        sent[slot].add(o);
        port.event(to, o, true);
    }

    private void retract(Ev o, Ev.Cause why) {
        if (owns(o.pos)) { kill(o, why); return; }
        int to = regionOf(o.pos, world, size);
        sent[slotOf(to)].remove(o);
        if (why != null) o.cause = why;
        port.event(to, o, false);
    }

    /** 사건 e가 자기 칸에 쓴 내용을 바꾼다. 실제로 값이 달라진 동안 그 칸을 읽은 사건만 다시 보게 한다. */
    private void change(Ev e, boolean write, long val, Ev.Cause why) {
        History h = tileAt(e.pos);
        long old = h.after(e.t, e.id);
        if (write) {
            e.val = val;
            if (!e.wrote) h.w.add(e);
        } else h.w.remove(e);
        e.wrote = write;
        if (border(e.pos)) {
            boolean present = false;
            long v = 0;
            for (int i = h.w.from(e.t, e.id); i < h.w.n && h.w.a[i].t == e.t && h.w.a[i].id == e.id; i++) { present = true; v = h.w.a[i].val; }
            for (int d = 0; d < 8; d++) if (near(e.pos, d)) port.tile(neighbor(d), e.pos, e.t, e.id, v, present, why);
        }
        if (h.after(e.t, e.id) != old) touched(e.pos, h, e.t, e.id, why);
    }

    private void touched(int pos, History h, int t, long id, Ev.Cause why) {
        // 다음에 이 칸을 쓰는 사건까지만 영향이 있다. 그 사건 자신도 이전 값을 읽었을 수 있어 포함한다
        int k = h.w.after(t, id), endT = Integer.MAX_VALUE;
        long endId = 0;
        if (k < h.w.n) { endT = h.w.a[k].t; endId = h.w.a[k].id; }
        int x = pos % world, y = pos / world;
        int near = pos - S * world - S, rows = (2 * S + 1) * world; // 나눗셈이 비싸서 다섯 줄 밖은 빼기 한 번으로 거른다
        int cx0 = Math.max(0, x - S - x0) / CHUNK, cx1 = Math.min(size - 1, x + S - x0) / CHUNK;
        int cy0 = Math.max(0, y - S - y0) / CHUNK, cy1 = Math.min(size - 1, y + S - y0) / CHUNK;
        for (int cy = cy0; cy <= cy1; cy++) for (int cx = cx0; cx <= cx1; cx++) {
            EvList l = events[cy * chunks + cx];
            for (int i = l.after(t, id); i < l.n; i++) {
                if (l.t[i] > endT) break;
                int p = l.pos[i] - near;
                if (p < 0 || p >= rows) continue;
                int far = Math.max(Math.abs(p % world - S), Math.abs(p / world - S));
                if (far > S) continue;
                Ev e = l.a[i];
                if (e.t == endT && e.id > endId) break;
                if (!e.done || e.queued || far > e.reach) continue;
                if (why != null) e.cause = why;
                push(e);
            }
        }
    }

    // ---------- 옆 구역과 전체를 맞추기 ----------
    /** 옆 구역 하나가 알아야 할 내용 전체 */
    public record Feed(int base, List<Ev> events, List<long[]> bases, List<long[]> versions) {}

    public Feed feedFor(int to) {
        int d = slotOf(to);
        List<Ev> evs = new ArrayList<>();
        for (int i = 0; i < sent[d].n; i++) evs.add(sent[d].a[i]);
        List<long[]> bases = new ArrayList<>(), vs = new ArrayList<>();
        for (int y = y0; y < y0 + size; y++) for (int x = x0; x < x0 + size; x++) {
            int pos = y * world + x;
            if (!border(pos) || !near(pos, d)) continue;
            History h = tileAt(pos);
            if (h.base != 0) bases.add(new long[]{pos, h.base});
            for (int i = 0; i < h.w.n; i++) {
                Ev e = h.w.a[i];
                if (i + 1 < h.w.n && h.w.a[i + 1].t == e.t && h.w.a[i + 1].id == e.id) continue;
                vs.add(new long[]{pos, e.t, e.id, e.val});
            }
        }
        return new Feed(base, evs, bases, vs);
    }

    /** 옆 구역이 보낸 전체 내용과 우리가 아는 것의 차이만 반영한다. 여러 번 받아도 결과가 같다. 차이가 난 가장 이른 틱을 돌려준다. */
    public int adopt(int from, Feed f) {
        int low = Integer.MAX_VALUE;
        int via = slotOf(from), since = Math.max(base, f.base);
        java.util.HashMap<Long, List<Ev>> want = new java.util.HashMap<>();
        for (Ev e : f.events) if (e.t > since) want.computeIfAbsent(e.id * 31 + e.t, k -> new ArrayList<>()).add(e);
        List<Ev> gone = new ArrayList<>();
        for (EvList l : events) for (int i = l.after(since, Long.MAX_VALUE); i < l.n; i++) {
            Ev e = l.a[i];
            if (e.via != via || e.dead) continue;
            List<Ev> w = want.get(e.id * 31 + e.t);
            boolean kept = false;
            if (w != null) for (int k = 0; k < w.size() && !kept; k++) if (w.get(k).same(e)) { w.remove(k); kept = true; }
            if (!kept) gone.add(e);
        }
        for (Ev e : gone) { low = Math.min(low, e.t); kill(e, null); }
        for (List<Ev> w : want.values()) for (Ev e : w) { low = Math.min(low, e.t); arrive(e, via); }

        java.util.HashMap<Integer, List<long[]>> by = new java.util.HashMap<>();
        java.util.HashMap<Integer, Long> baseOf = new java.util.HashMap<>();
        for (long[] b : f.bases) baseOf.put((int) b[0], b[1]);
        for (long[] v : f.versions) by.computeIfAbsent((int) v[0], k -> new ArrayList<>()).add(v);
        int nx = from % grid * size, ny = from / grid * size;
        for (int y = Math.max(ny, y0 - S); y < Math.min(ny + size, y0 + size + S); y++)
            for (int x = Math.max(nx, x0 - S); x < Math.min(nx + size, x0 + size + S); x++) {
                int pos = y * world + x;
                History h = tileAt(pos);
                List<long[]> vs = by.getOrDefault(pos, List.of());
                if (f.base <= base) { // 우리가 굳힌 시점의 값을 받은 이력에서 구한다
                    long v = baseOf.getOrDefault(pos, 0L);
                    for (long[] w : vs) if (w[1] <= base) v = w[3];
                    if (v != h.base) { low = Math.min(low, base); h.base = v; if (h.w.n == 0 || h.w.a[0].t > base) touched(pos, h, base, Long.MAX_VALUE, null); }
                }
                List<Ev> mine = new ArrayList<>();
                for (int i = h.w.after(since, Long.MAX_VALUE); i < h.w.n; i++) mine.add(h.w.a[i]);
                int m = 0;
                for (long[] w : vs) {
                    if (w[1] <= since) continue;
                    while (m < mine.size() && Ev.cmp(mine.get(m).t, mine.get(m).id, (int) w[1], w[2]) < 0) { Ev e = mine.get(m++); low = Math.min(low, e.t); neighborTile(pos, e.t, e.id, 0, false, null); }
                    if (m < mine.size() && mine.get(m).t == w[1] && mine.get(m).id == w[2] && mine.get(m++).val == w[3]) continue;
                    low = Math.min(low, (int) w[1]);
                    neighborTile(pos, (int) w[1], w[2], w[3], true, null);
                }
                while (m < mine.size()) { Ev e = mine.get(m++); low = Math.min(low, e.t); neighborTile(pos, e.t, e.id, 0, false, null); }
            }
        return low;
    }

    // ---------- 저장된 그림과 굳히기 ----------
    /** 틱 h의 그림. 이것과 h 뒤의 기록, 옆 구역의 소식만 있으면 이 구역을 되살릴 수 있다. */
    public record Image(int region, int tick, List<long[]> tiles, List<Ev> events) {
        public long digest() {
            long d = Hash.of(region, tick, 1);
            for (long[] t : tiles) d += Hash.of(t[0], t[1], 3);
            for (Ev e : events) d += e.digest();
            return d;
        }
    }

    public Image image(int h) {
        List<long[]> ts = new ArrayList<>();
        for (int y = y0; y < y0 + size; y++) for (int x = x0; x < x0 + size; x++) {
            long v = tileAt(y * world + x).after(h, Long.MAX_VALUE);
            if (v != 0) ts.add(new long[]{y * world + x, v});
        }
        List<Ev> es = new ArrayList<>();
        for (EvList l : events) for (int i = l.after(h, Long.MAX_VALUE); i < l.n; i++) if (l.a[i].fromT <= h && l.a[i].via == -1 && !l.a[i].dead) es.add(l.a[i]);
        for (EvList l : sent) for (int i = l.after(h, Long.MAX_VALUE); i < l.n; i++) if (l.a[i].fromT <= h) es.add(l.a[i]);
        return new Image(index, h, ts, es);
    }

    public void restore(Image im) {
        base = im.tick;
        for (long[] t : im.tiles) setBase((int) t[0], t[1]);
        for (Ev e : im.events) {
            Ev c = new Ev(e.t, e.id, e.pos, e.type, e.st, e.st2, e.fromT, e.fromPos);
            if (owns(c.pos)) insert(c); else restoreSent(c);
        }
    }

    public static Image genesis(Rules rules, int index, int size) {
        List<long[]> ts = new ArrayList<>();
        List<Ev> es = new ArrayList<>();
        int world = rules.map.size;
        rules.genesis(new Rules.Start() {
            public void tile(int pos, long v) { if (regionOf(pos, world, size) == index) ts.add(new long[]{pos, v}); }
            public void event(Ev e) { if (regionOf(e.pos, world, size) == index) es.add(e); }
        });
        return new Image(index, 0, ts, es);
    }

    /** 틱 h까지의 이력을 버린다. h까지 계산이 확정된 뒤에만 불러야 한다. */
    public void fold(int h) {
        if (h <= base) return;
        if (pending() <= h) throw new IllegalStateException("아직 틱 " + pending() + "의 일이 남았는데 " + h + "까지 굳히려 함");
        for (History t : tiles) t.fold(h);
        for (EvList l : events) {
            l.dropThrough(h);
            for (int i = 0; i < l.n; i++) if (l.a[i].cause != null && l.a[i].cause.t() <= h) l.a[i].cause = null;
        }
        for (EvList l : sent) l.dropThrough(h);
        base = h;
    }

    // ---------- 보기 ----------
    public long tileAfter(int pos, int t) { return tileAt(pos).after(t, Long.MAX_VALUE); }

    /** 틱 t의 이 구역 지문. 모든 구역을 더하면 기준 프로그램의 digest()와 같아야 한다. */
    public long digest(int t) {
        long d = 0;
        for (int y = y0; y < y0 + size; y++) for (int x = x0; x < x0 + size; x++) {
            long v = tileAfter(y * world + x, t);
            if (v != 0) d += Hash.of(y * world + x, v, 3);
        }
        for (EvList l : events) for (int i = l.after(t, Long.MAX_VALUE); i < l.n; i++) if (l.a[i].fromT <= t && !l.a[i].dead && l.a[i].type != Ev.COMMAND) d += l.a[i].digest();
        return d;
    }

    public interface TileSink { void accept(int pos, int t, long val); }

    /** (t1, t2] 사이에 바뀐 칸 */
    public void changes(int t1, int t2, TileSink sink) {
        for (int y = y0; y < y0 + size; y++) for (int x = x0; x < x0 + size; x++) {
            EvList w = tileAt(y * world + x).w;
            for (int i = w.after(t1, Long.MAX_VALUE); i < w.n && w.a[i].t <= t2; i++) sink.accept(y * world + x, w.a[i].t, w.a[i].val);
        }
    }

    /** (t1, t2] 사이에 길 위에 있는 행위자들. 도착하는 구역이 알려 준다. */
    public void trips(int t1, int t2, java.util.function.Consumer<Ev> sink) {
        for (EvList l : events) for (int i = l.after(t1, Long.MAX_VALUE); i < l.n && l.a[i].t <= t2 + Rules.MAX_WALK; i++) {
            Ev e = l.a[i];
            if (e.fromT < t2 && !e.dead && (e.type == Ev.RESIDENT || e.type == Ev.STORM || e.type == Ev.SEED || e.type == Ev.EMBER)) sink.accept(e);
        }
    }

    // ---------- 가정 계산(WhatIf)이 읽는 것 ----------
    long before(int pos, int t, long id) { return tileAt(pos).before(t, id); }
    long after(int pos, int t, long id) { return tileAt(pos).after(t, id); }
    /** 이 칸을 (t, id) 뒤에 읽은 사건. 이 칸이 다음에 쓰일 때까지만 */
    void readers(int pos, int t, long id, java.util.function.Consumer<Ev> sink) {
        EvList w = tileAt(pos).w;
        int k = w.after(t, id), endT = k < w.n ? w.a[k].t : Integer.MAX_VALUE;
        long endId = k < w.n ? w.a[k].id : 0;
        int x = pos % world, y = pos / world;
        int near = pos - S * world - S, rows = (2 * S + 1) * world; // 나눗셈이 비싸서 다섯 줄 밖은 빼기 한 번으로 거른다
        for (int cy = Math.max(0, y - S) / CHUNK; cy <= Math.min(size - 1, y + S) / CHUNK; cy++) for (int cx = Math.max(0, x - S) / CHUNK; cx <= Math.min(size - 1, x + S) / CHUNK; cx++) {
            EvList l = events[cy * chunks + cx];
            for (int i = l.after(t, id); i < l.n; i++) {
                if (l.t[i] > endT) break;
                int p = l.pos[i] - near;
                if (p < 0 || p >= rows) continue;
                int far = Math.max(Math.abs(p % world - S), Math.abs(p / world - S));
                if (far > S) continue;
                Ev e = l.a[i];
                if (e.t == endT && e.id > endId) break;
                if (e.done && far <= e.reach) sink.accept(e);
            }
        }
        if (k < w.n) sink.accept(w.a[k]);
    }

    /** t 뒤에 있는 수정들. 그림에는 들어 있지 않다. */
    public List<Ev> commandsAfter(int t) {
        List<Ev> found = new ArrayList<>();
        for (EvList l : events) for (int i = l.after(t, Long.MAX_VALUE); i < l.n; i++) if (l.a[i].type == Ev.COMMAND && !l.a[i].dead) found.add(l.a[i]);
        return found;
    }

    /** 이 사건을 내보낸 사건. 굳힌 과거거나 처음부터 있던 것이면 null */
    public Ev parentOf(Ev e) {
        if (e.type == Ev.COMMAND || e.fromT <= base) return null;
        EvList l = chunkAt(e.fromPos);
        for (int i = l.from(e.fromT, Long.MIN_VALUE); i < l.n && l.t[i] == e.fromT; i++)
            if (l.pos[i] == e.fromPos) for (Ev o : l.a[i].outs) if (o == e) return l.a[i];
        return null;
    }

    /** (t, id) 직전에 이 칸에 마지막으로 쓴 사건 */
    public Ev writerBefore(int pos, int t, long id) {
        EvList w = tileAt(pos).w;
        int i = w.from(t, id);
        return i == 0 ? null : w.a[i - 1];
    }

    /** (t1, t2] 사이에 이 칸에서 far칸 안에서 일어난 사건 */
    public List<Ev> around(int pos, int far, int t1, int t2) {
        List<Ev> found = new ArrayList<>();
        int x = pos % world, y = pos / world;
        for (int cy = Math.max(y0, y - far) / CHUNK; cy <= Math.min(y0 + size - 1, y + far) / CHUNK; cy++)
            for (int cx = Math.max(x0, x - far) / CHUNK; cx <= Math.min(x0 + size - 1, x + far) / CHUNK; cx++) {
                EvList l = events[(cy - y0 / CHUNK) * chunks + cx - x0 / CHUNK];
                for (int i = l.after(t1, Long.MAX_VALUE); i < l.n && l.t[i] <= t2; i++)
                    if (Math.abs(l.pos[i] % world - x) <= far && Math.abs(l.pos[i] / world - y) <= far && l.a[i].done) found.add(l.a[i]);
            }
        return found;
    }

    public Ev lookup(int t, long id, int pos) {
        EvList l = chunkAt(pos);
        for (int i = l.from(t, id); i < l.n && l.a[i].t == t && l.a[i].id == id; i++) if (l.a[i].pos == pos && !l.a[i].dead) return l.a[i];
        return null;
    }

    /** 틱 t까지 이 칸에 마지막으로 쓴 사건 */
    public Ev writerOf(int pos, int t) {
        EvList w = tileAt(pos).w;
        int i = w.after(t, Long.MAX_VALUE);
        return i == 0 ? null : w.a[i - 1];
    }

    public long eventCount() {
        long n = 0;
        for (EvList l : events) n += l.n;
        return n;
    }
}
