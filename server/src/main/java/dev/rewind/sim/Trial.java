package dev.rewind.sim;

import dev.rewind.node.*;
import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.util.*;

/** 시험 한 판: 방문자가 과거를 고치는 동안 서버를 죽이고 끊고, 끝나면 기준 프로그램과 비교한다. */
public final class Trial {
    public static final Config SMALL = new Config(5, 0, 96, 32, 2, 20, 400, 80, 500, 48, 500);

    public final long seed;
    final World w;
    final Random rnd;
    final Rules rules;
    public String failure;
    public int kills, pauses, cuts, blackouts, edits, cancels, acked, refused, unanswered, midChecks, hitDuring, folds;
    /** 같은 장애와 같은 수정에서, 5초(또는 1초)마다 저장하는 서버였다면 잃었을 수정의 수 */
    public int lostEvery5, lostEvery1;
    private final List<long[]> killLog = new ArrayList<>(), ackLog = new ArrayList<>();

    private static final class Want { long req; int tick; int[] spots; long target; boolean cancel, settled; long index; }
    private final List<Want> wants = new ArrayList<>();
    private boolean chaos = true;

    public Trial(long seed) { this(seed, 1); }
    /** harsh: 장애 간격을 몇 배로 줄일지 */
    public Trial(long seed, double harsh) {
        this.seed = seed;
        rnd = new Random(seed * 7919 + 1);
        long ws = seed;
        Terrain map;
        while ((map = new Terrain(ws, SMALL.world())).sites.length < 4) ws += 1000;
        rules = new Rules(map);
        Config c = new Config(SMALL.servers(), ws, SMALL.world(), SMALL.region(), SMALL.copies(), SMALL.tickMs(), SMALL.window(), SMALL.foldEvery(), SMALL.start(), SMALL.ahead(), SMALL.deadAfter());
        w = new World(c, rules, seed);
        this.harsh = harsh;
    }
    private final double harsh;

    private int up() { int n = 0; for (var x : w.m) if (x.up() && !x.paused) n++; return n; }
    private Node some() {
        List<Node> l = new ArrayList<>();
        for (var x : w.m) if (x.up() && !x.paused) l.add(x.node);
        return l.isEmpty() ? null : l.get(rnd.nextInt(l.size()));
    }
    private long ms(int lo, int hi) { return (lo + rnd.nextInt(hi - lo)) * 1000L; }

    public Trial run() {
        w.run(2_000_000);
        w.at(0, this::visitor);
        w.at(ms(100, 600), this::trouble);
        w.at(ms(100, 600), this::look);
        w.run(14_000_000);
        chaos = false;
        w.heal();
        w.run(w.now + 9_000_000); // 답을 못 받은 요청까지 끝나기를 기다린다
        for (int i = 0; i < 40 && w.broken == null && !quiet(); i++) w.run(w.now + 500_000);
        if (w.broken == null) finish();
        failure = w.broken;
        lostEvery5 = lostIfSaving(5_000_000);
        lostEvery1 = lostIfSaving(1_000_000);
        return this;
    }

    /**
     * 비교 대상: 구역마다 서버 한 대가 맡고, every마다 상태를 통째로 저장하고, 죽으면 마지막 저장본에서 이어 간다.
     * 우리가 답한 시각과 서버가 죽은 시각을 그대로 써서, 답한 뒤 다음 저장 전에 맡은 서버가 죽은 수정을 센다.
     */
    private int lostIfSaving(long every) {
        int lost = 0;
        for (long[] a : ackLog) {
            long save = (a[0] / every + 1) * every;
            for (long[] k : killLog) if (k[1] == a[1] && k[0] > a[0] && k[0] < save) { lost++; break; }
        }
        return lost;
    }

    // ---------- 방문자 ----------
    private void visitor() {
        if (!chaos) return;
        w.at((long) (ms(80, 700)), this::visitor);
        Node g = some();
        if (g == null) return;
        Want x = new Want();
        x.req = rnd.nextLong();
        List<Want> old = wants.stream().filter(o -> !o.cancel && o.index > 0).toList();
        if (!old.isEmpty() && rnd.nextInt(5) == 0) { x.cancel = true; x.target = old.get(rnd.nextInt(old.size())).index; cancels++; }
        else {
            int back = rnd.nextInt(4) == 0 ? -1 : rnd.nextInt(SMALL.window() + 60);
            x.tick = back < 0 ? -1 : Math.max(1, g.nowTick - back);
            int op = rnd.nextInt(5), n = op == Rules.PLANT ? 1 + rnd.nextInt(5) : 1;
            x.spots = new int[2 * n];
            int at = op == Rules.GIFT || rnd.nextInt(3) > 0 ? rules.map.sites[rnd.nextInt(rules.map.sites.length)] : rnd.nextInt(rules.map.size * rules.map.size);
            for (int i = 0; i < n; i++) {
                int px = at % rules.map.size + (op == Rules.GIFT ? 0 : rnd.nextInt(9) - 4), py = at / rules.map.size + (op == Rules.GIFT ? 0 : rnd.nextInt(9) - 4);
                px = Math.clamp(px, 0, rules.map.size - 1); py = Math.clamp(py, 0, rules.map.size - 1);
                x.spots[2 * i] = py * rules.map.size + px;
                x.spots[2 * i + 1] = op;
            }
            edits++;
        }
        wants.add(x);
        ask(x, 0);
    }

    private void ask(Want x, int tries) {
        if (x.settled || tries > 30) return;
        Node g = some();
        w.at(1_200_000, () -> ask(x, tries + 1)); // 답이 없으면 같은 번호로 다른 서버에 다시 묻는다
        if (g == null) return;
        Node.Answer a = i -> {
            if (i == 0 || x.settled) { if (i != 0 && x.index != i) w.fail("같은 요청의 답이 바뀜 " + x.index + " -> " + i); return; }
            x.settled = true;
            x.index = i;
            if (i > 0) {
                acked++;
                if (x.spots != null) ackLog.add(new long[]{w.now, Region.regionOf(x.spots[0], rules.map.size, SMALL.region()) % w.m.length});
                if (chaos && rnd.nextBoolean()) firstSettled(i, 0);
                // 세 번에 한 번은 재계산이 한창일 때를 노려 죽인다
                if (chaos && rnd.nextInt(3) == 0) w.at(rnd.nextInt(60_000), () -> { if (chaos && up() > 2) { hitDuring++; crash(rnd.nextInt(5)); } });
            } else refused++;
        };
        if (x.cancel) g.cancel(x.req, x.target, a); else g.edit(x.req, x.tick, x.spots, a);
    }

    // ---------- 장애 ----------
    private void crash(int i) {
        if (!w.m[i].up()) return;
        kills++;
        killLog.add(new long[]{w.now, i});
        w.kill(i);
        w.at(ms(50, 3000), () -> w.boot(i));
    }

    private void trouble() {
        if (!chaos) return;
        w.at((long) (ms(200, 1500) / harsh), this::trouble);
        int i = rnd.nextInt(5), n = w.m.length;
        switch (rnd.nextInt(10)) {
            case 0, 1, 2 -> crash(i);
            case 3 -> { crash(i); crash((i + 1 + rnd.nextInt(n - 1)) % n); }
            case 4, 5 -> { pauses++; w.pause(i, ms(50, 2500)); }
            case 6 -> { // 한 대를 떼어 낸다
                cuts++;
                for (int k = 0; k < n; k++) w.cut[i][k] = w.cut[k][i] = true;
                w.at(ms(200, 2500), () -> { for (int k = 0; k < n; k++) w.cut[i][k] = w.cut[k][i] = false; });
            }
            case 7 -> { // 한쪽 방향만, 또는 둘로 갈라진다
                cuts++;
                boolean[][] c = new boolean[n][n];
                int side = rnd.nextInt(1 << n);
                boolean oneWay = rnd.nextBoolean();
                for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) c[a][b] = (side >> a & 1) != (side >> b & 1) && (!oneWay || (side >> a & 1) == 1);
                for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) w.cut[a][b] |= c[a][b];
                w.at(ms(200, 1500), () -> { for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) if (c[a][b]) w.cut[a][b] = false; });
            }
            case 8 -> {
                w.drop = 0.02 + rnd.nextDouble() * 0.1; w.reorder = 0.1;
                w.at(ms(200, 1500), () -> { w.drop = 0; w.reorder = 0; });
            }
            case 9 -> { if (rnd.nextInt(3) == 0) { blackouts++; for (int k = 0; k < n; k++) crash(k); } else crash(i); }
        }
    }

    // ---------- 확인 ----------
    /** 도는 중에도, 지도자가 확정이라고 말한 틱의 세계가 정답과 같은지 본다. */
    private void look() {
        if (!chaos) return;
        w.at(ms(300, 1500), this::look);
        Node g = some();
        if (g != null && g.settled > 0 && check(g, g.settled, g.settledVersion, true)) midChecks++;
    }

    /** 수정이 막 확정됐다고 화면에 뜨는 첫 순간을 노린다. 확정을 너무 일찍 선언하는 잘못은 이때 드러난다. */
    private void firstSettled(long index, int tries) {
        w.at(500, () -> {
            if (!chaos || tries > 800) return;
            Node g = null;
            for (var x : w.m) if (x.up() && !x.paused && x.node.settledVersion >= index && x.node.settled > 0) g = x.node;
            if (g == null) { firstSettled(index, tries + 1); return; }
            if (check(g, g.settled, g.settledVersion, true)) midChecks++;
        });
    }

    private boolean check(Node g, int tick, long version, boolean loose) {
        TreeMap<Long, Meta.Edit> all = truthAt(version);
        if (all == null) return false;
        boolean any = false;
        long[] want = null;
        for (var t : g.trusted.entrySet()) for (int s : t.getValue()) {
            Node x = w.m[s].node;
            if (x == null || !x.ready(t.getKey())) { if (loose) continue; w.fail("구역 " + t.getKey() + "을 맡은 서버 " + s + "가 준비 안 됨"); return false; }
            Region e = x.engine(t.getKey());
            if (loose && (x.meta.version != version || tick < e.base)) continue;
            if (want == null) {
                Reference r = new Reference(rules);
                for (Meta.Edit d : all.values()) r.add(Meta.eventsOf(d));
                want = r.run(tick).digests(SMALL.region());
            }
            any = true;
            if ((loose ? !sameTiles(e, all, tick) : e.digest(tick) != want[t.getKey()])) {
                if (System.getProperty("why") != null) {
                    Reference r = new Reference(rules);
                    for (Meta.Edit d : all.values()) { r.add(Meta.eventsOf(d)); System.out.println("수정 " + d.index() + " 틱 " + d.tick()); }
                    int k = e.base + 1;
                    for (; k <= tick; k++) if (!sameTiles(e, all, k)) break;
                    r.run(k);
                    for (int p = 0; p < r.tiles.length; p++) if (e.owns(p) && r.tiles[p] != e.tileAfter(p, k)) System.out.println("칸 " + p + " 정답 " + Tile.kind(r.tiles[p]) + "/" + Tile.born(r.tiles[p]) + " 구역 " + Tile.kind(e.tileAfter(p, k)) + "/" + Tile.born(e.tileAfter(p, k)) + " 쓴 사건 " + e.writerOf(p, k));
                    for (Ev v : r.queue) if (e.owns(v.pos) && v.t <= tick + 60 && v.type != Ev.COMMAND) { Ev o = e.lookup(v.t, v.id, v.pos); if (o == null || !o.same(v)) System.out.println("정답 사건 " + v + " 구역 " + o); }
                    System.out.println("처음 다른 틱 " + k + " 물어본 서버 " + g.id + " 지금 확정 " + g.settled);
                    for (var y : w.m) if (y.up()) { System.out.print((y.paused ? "(정지) " : "") + y.node.describe()); Region o = y.node.engine(t.getKey()); if (o != null) System.out.println("   같음? " + (o.digest(k) == r.digests(SMALL.region())[t.getKey()])); }
                } w.fail("구역 " + t.getKey() + " 서버 " + s + " 틱 " + tick + " 판 " + version + "이 정답과 다름" + (loose ? " (도는 중)" : "")); return false; }
        }
        return any;
    }

    private Reference lastRef;
    private long lastKey = -1;
    /** 도는 중에는 칸만 본다. 확정 틱 뒤에 도착할 사건은 아직 오는 중일 수 있고, 확정이라고 말한 적도 없다. */
    private boolean sameTiles(Region e, TreeMap<Long, Meta.Edit> all, int tick) {
        long key = tick * 100000L + all.size() + w.now * 31;
        if (key != lastKey) {
            lastRef = new Reference(rules);
            for (Meta.Edit d : all.values()) lastRef.add(Meta.eventsOf(d));
            lastRef.run(tick);
            lastKey = key;
        }
        for (int p = 0; p < lastRef.tiles.length; p++) if (e.owns(p) && lastRef.tiles[p] != e.tileAfter(p, tick)) return false;
        return true;
    }

    /** 확정된 기록을 따로 처음부터 읽어 그 판까지의 수정 목록을 만든다. */
    private TreeMap<Long, Meta.Edit> truthAt(long version) {
        TreeMap<Long, Meta.Edit> all = new TreeMap<>();
        Meta meta = new Meta(w.cfg.regions());
        for (long i = 1; i <= version; i++) {
            byte[] d = w.truth.get(i);
            if (d == null) return null;
            meta.replay(i, d, all);
        }
        return all;
    }

    private boolean quiet() {
        long v = -1;
        for (var x : w.m) v = Math.max(v, x.node.meta.version);
        for (var x : w.m) for (var t : x.node.trusted.entrySet()) for (int k : t.getValue()) if (!w.m[k].node.ready(t.getKey())) return false;
        for (var x : w.m) if (x.node.settledVersion != v || x.node.nowTick - x.node.settled > 20 || x.node.trusted.size() < w.cfg.regions()) return false;
        // 장애가 끝났으면 모양도 처음으로 돌아와야 한다: 구역마다 두 벌 모두 믿을 수 있고, 일이 고르게 나뉘고, 굳히기가 밀리지 않는다
        Node g = w.m[0].node;
        int[] load = new int[w.m.length];
        for (int r = 0; r < w.cfg.regions(); r++) {
            if (g.meta.assign[r].length != w.cfg.copies()) return false;
            for (int s : g.meta.assign[r]) { load[s]++; if (!g.trusted.get(r).contains(s)) return false; }
        }
        if (Arrays.stream(load).max().getAsInt() - Arrays.stream(load).min().getAsInt() > 1) return false;
        return g.meta.horizon == g.meta.discard && g.nowTick - g.meta.horizon <= w.cfg.window() + 2 * w.cfg.foldEvery();
    }

    private void finish() {
        if (!quiet()) {
            StringBuilder b = new StringBuilder("장애가 끝났는데 처음 모양으로 돌아오지 못함: 배정 " + Arrays.deepToString(w.m[0].node.meta.assign) + " 믿음 " + w.m[0].node.trusted);
            for (var x : w.m) b.append(" [").append(x.id).append(" 지금 ").append(x.node.nowTick).append(" 확정 ").append(x.node.settled).append(" 판 ").append(x.node.settledVersion).append('/').append(x.node.meta.version)
                .append(" 지도자 ").append(x.node.raft.leader).append(" 굳힘 ").append(x.node.meta.horizon).append('/').append(x.node.meta.discard).append(" 구역 ").append(x.node.trusted.keySet()).append(']');
            if (System.getProperty("why") != null) for (var x : w.m) System.out.print(x.node.describe());
            w.fail(b.toString());
            return;
        }
        Node g = w.m[0].node;
        folds = g.meta.discard / SMALL.foldEvery();
        if (!check(g, g.settled, g.settledVersion, false) && w.broken == null) w.fail("비교할 구역이 없음");
        Meta meta = new Meta(w.cfg.regions());
        TreeMap<Long, Meta.Edit> all = new TreeMap<>();
        w.truth.forEach((i, d) -> meta.replay(i, d, all));
        for (Want x : wants) {
            if (!x.settled) { unanswered++; continue; }
            Long i = meta.requests.get(x.req);
            if (i == null || i != x.index) w.fail("답한 요청이 기록에 없음: " + x.index + " / " + i);
        }
        if (unanswered > 0) w.fail("끝까지 답을 못 받은 요청 " + unanswered);
    }

    public static void main(String[] a) throws Exception {
        long from = Long.parseLong(a[0]), count = Long.parseLong(a[1]);
        double harsh = a.length > 2 ? Double.parseDouble(a[2]) : 1;
        String broken = a.length > 3 ? a[3] : "none";
        Node.sabotage(broken);
        int threads = Runtime.getRuntime().availableProcessors();
        long t0 = System.nanoTime();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        long[] sum = new long[13];
        List<String> bad = Collections.synchronizedList(new ArrayList<>());
        for (long s = from; s < from + count; s++) {
            long seed = s;
            pool.submit(() -> {
                Trial t;
                try { t = new Trial(seed, harsh).run(); } catch (Throwable e) { e.printStackTrace(); bad.add(seed + ": " + e); return; }
                synchronized (sum) {
                    int[] v = {t.kills, t.pauses, t.cuts, t.blackouts, t.acked, t.refused, t.midChecks, t.hitDuring, t.folds, t.edits + t.cancels, t.ackLog.size(), t.lostEvery5, t.lostEvery1};
                    for (int i = 0; i < v.length; i++) sum[i] += v[i];
                }
                if (t.failure != null) bad.add(seed + ": " + t.failure);
            });
        }
        pool.shutdown();
        pool.awaitTermination(1, java.util.concurrent.TimeUnit.HOURS);
        System.out.printf("%d판, 종료 %d, 정지 %d, 단절 %d, 전체종료 %d, 확정 %d, 거절 %d, 도는중확인 %d, 재계산중종료 %d, 굳힘 %d, 요청 %d, %.1f초%n", count, sum[0], sum[1], sum[2], sum[3], sum[4], sum[5], sum[6], sum[7], sum[8], sum[9], (System.nanoTime() - t0) / 1e9);
        String csv = System.getProperty("csv");
        if (csv != null) {
            var f = java.nio.file.Path.of(csv);
            java.nio.file.Files.createDirectories(f.toAbsolutePath().getParent());
            StringBuilder b = new StringBuilder(java.nio.file.Files.exists(f) ? "" : "off,from,trials,failed,kills,pauses,cuts,blackouts,acked,refused,mid_checks,kills_during_redo,folds,requests,edits,lost_save5,lost_save1\n");
            b.append(broken).append(',').append(from).append(',').append(count).append(',').append(bad.size());
            for (long v : sum) b.append(',').append(v);
            java.nio.file.Files.writeString(f, b.append('\n'), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }
        System.out.println("끈 것 " + broken + " 실패 " + bad.size());
        bad.stream().limit(a.length > 4 ? Integer.parseInt(a[4]) : 8).forEach(System.out::println);
    }
}
