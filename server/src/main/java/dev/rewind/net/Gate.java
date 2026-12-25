package dev.rewind.net;

import dev.rewind.find.*;
import dev.rewind.node.Config;
import dev.rewind.node.Meta;
import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 입구. 서버 프로세스를 띄우고 죽이고, 화면의 요청을 살아 있는 서버에 넘긴다.
 * 세계의 상태는 하나도 갖지 않는다. 입구가 꺼져도 서버들의 디스크만 있으면 세계가 이어진다.
 */
public final class Gate implements Web.Handler {
    private static final int KILL = 5, VERIFY = 7, FIND = 8, FOUND = 9, STOP = 10, RESTART_MS = 7000;

    /** 서버 하나가 마지막으로 알려 온 상태 */
    private record Brief(long at, int now, int settled, long settledVersion, long version, int horizon, int discard, int leader, long term, long commit, long executed, long events, int regions, int[][] assign, int[][] trusted) {}
    private static final class Server { Process p; Link link; volatile Brief brief; long backAt; int port; }
    private record Wait(CompletableFuture<byte[]> f, int server) {}

    private final Config cfg;
    private final Path dir;
    private final int basePort, heap;
    private final Server[] servers;
    private final Map<Long, Wait> waits = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong rids = new java.util.concurrent.atomic.AtomicLong();
    private final Set<Web.Client> clients = ConcurrentHashMap.newKeySet();
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private volatile int current;
    private volatile int kills;
    private long lastKill;
    /** "기록됨"이라고 답한 수정 -> 지금 세계에 있어야 하는가(취소를 답했으면 false) */
    private final Map<Long, Boolean> acked = new ConcurrentHashMap<>();
    /** 서버들이 실제로 갖고 있는 수정 목록. 1초마다 새로 받아 답한 것과 맞춰 본다. */
    private volatile byte[] history = {};
    private volatile int lost;
    private volatile boolean auditing;
    private long auditAt;
    private final long bootAt = System.currentTimeMillis();
    /** 확정 틱이 멈춘 채로 있던 가장 긴 시간(서버를 죽인 뒤) */
    private volatile long lastStop;
    private long movedAt, seenTick = -1, seenVersion = -1;
    private final Rules rules;
    private final Desk desk;

    public static void main(String[] a) throws Exception {
        Map<String, String> o = new HashMap<>();
        for (String s : a) { String[] kv = s.split("=", 2); o.put(kv[0], kv.length > 1 ? kv[1] : ""); }
        new Gate(o);
    }

    private Gate(Map<String, String> o) throws Exception {
        int port = Integer.parseInt(o.getOrDefault("port", "8080"));
        basePort = Integer.parseInt(o.getOrDefault("base", "7100"));
        heap = Integer.parseInt(o.getOrDefault("heap", "500"));
        dir = Path.of(o.getOrDefault("dir", ".run")).resolve("v2"); // 기록 형식이 바뀌면 번호를 올려 옛 기록과 섞이지 않게 한다
        Files.createDirectories(dir);
        Path c = dir.resolve("config");
        if (!Files.exists(c)) Files.write(c, Config.demo(Integer.parseInt(o.getOrDefault("servers", "5"))).save());
        cfg = Config.of(Files.readAllBytes(c));
        rules = new Rules(new Terrain(cfg.seed(), cfg.world()));
        desk = new Desk(rules, this::moment);
        servers = new Server[cfg.servers()];
        for (int i = 0; i < servers.length; i++) {
            Server s = servers[i] = new Server();
            int id = i;
            s.port = basePort + i;
            spawn(i);
            s.link = new Link(s.port, new byte[]{(byte) NodeMain.FROM_GATE}, m -> fromNode(id, m), () -> lost(id));
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { for (Server s : servers) s.p.destroyForcibly(); }));
        Path web = o.containsKey("web") ? Path.of(o.get("web")) : null;
        new Web(port, web, this);
        System.out.println("http://localhost:" + port + " 에서 볼 수 있습니다. 끝내려면 Ctrl+C");
        while (true) { Thread.sleep(100); beat(); }
    }

    private void spawn(int i) throws IOException {
        Path d = dir.resolve("" + i);
        Files.createDirectories(d);
        servers[i].p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx" + heap + "m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"),
            "dev.rewind.net.NodeMain", "" + i, "" + basePort, d.toString(), "" + ProcessHandle.current().pid())
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(dir.resolve("server-" + i + ".log").toFile())).start();
        servers[i].backAt = 0;
    }

    // ---------- 서버와 주고받기 ----------
    private void fromNode(int id, byte[] m) {
        Buf b = new Buf(m);
        long rid = b.num();
        byte[] d = b.bytes();
        if (rid > 0) { Wait w = waits.remove(rid); if (w != null) w.f.complete(d); return; }
        Buf q = new Buf(d);
        int[][] as = new int[cfg.regions()][], tr = new int[cfg.regions()][];
        Brief p = new Brief(System.nanoTime() / 1_000_000, q.i32(), q.i32(), q.num(), q.num(), q.i32(), q.i32(), q.i32(), q.num(), q.num(), q.num(), q.num(), q.i32(), as, tr);
        for (int[][] x : List.of(as, tr)) for (int r = 0; r < x.length; r++) { x[r] = new int[q.i32()]; for (int k = 0; k < x[r].length; k++) x[r][k] = q.i32(); }
        servers[id].brief = p;
    }

    private void lost(int id) {
        servers[id].brief = null;
        waits.values().removeIf(w -> { if (w.server == id) w.f.complete(null); return w.server == id; });
    }

    /** 지금 물어보기 좋은 서버. 확정 소식이 가장 앞선 쪽을 고르되 되도록 바꾸지 않는다. */
    private int pick(int not) {
        long t = System.nanoTime() / 1_000_000;
        int best = -1;
        for (int i = 0; i < servers.length; i++) {
            Brief b = servers[i].brief;
            if (i == not || b == null || t - b.at > 400) continue;
            if (best < 0 || better(b, servers[best].brief, i == current)) best = i;
        }
        if (best >= 0) current = best;
        return best;
    }
    private static boolean better(Brief a, Brief b, boolean mine) {
        if (b == null || a.settledVersion != b.settledVersion) return b == null || a.settledVersion > b.settledVersion;
        return a.settled > b.settled + (mine ? -3 : 3);
    }

    /** 답이 올 때까지 서버를 바꿔 가며 묻는다. 수정은 요청 번호가 같아서 여러 번 보내도 한 번만 반영된다. */
    private byte[] call(byte[] body, long totalMs) {
        long end = System.nanoTime() / 1_000_000 + totalMs;
        int not = -1;
        while (System.nanoTime() / 1_000_000 < end) {
            int s = pick(not);
            if (s < 0) { not = -1; sleep(50); continue; }
            long rid = rids.incrementAndGet();
            var f = new CompletableFuture<byte[]>();
            waits.put(rid, new Wait(f, s));
            servers[s].link.send(new Buf().num(rid).raw(body, 0, body.length).done());
            byte[] d = null;
            try { d = f.get(1200, TimeUnit.MILLISECONDS); } catch (Exception e) { waits.remove(rid); }
            if (d != null && d.length > 0) return d;
            not = s;
            sleep(40);
        }
        return null;
    }
    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); } }

    // ---------- 화면과 주고받기 ----------
    public void open(Web.Client c) { clients.add(c); }
    public void close(Web.Client c) { clients.remove(c); }

    public byte[] page(String path) {
        if (!path.equals("/terrain")) return null;
        Buf b = new Buf().num(cfg.world()).num(cfg.region()).num(cfg.tickMs()).num(Config.DAY).num(cfg.window()).num(cfg.servers());
        b.raw(rules.map.ground, 0, rules.map.ground.length).num(rules.map.sites.length);
        for (int s : rules.map.sites) b.num(s);
        return b.done();
    }

    public void message(Web.Client c, byte[] m) {
        Buf b = new Buf(m);
        long rid = b.num();
        int kind = b.u8();
        byte[] rest = Arrays.copyOfRange(b.a, b.r - 1, b.n);
        switch (kind) {
            case NodeMain.VIEW -> {
                int region = b.i32(), what = b.u8();
                if (region < 0 || region >= cfg.regions() || what > 2) return;
                if (what == 0) { int t1 = b.i32(), t2 = b.i32(); b.bool(); if (t1 < 0 || t2 < t1 || t2 - t1 > (b.bool() ? 200 : cfg.window() * 2)) return; }
                else { int t = what == 1 ? 0 : b.i32(); if (what == 2) b.i64(); int pos = b.i32(); if (pos < 0 || pos >= cfg.world() * cfg.world() || Region.regionOf(pos, cfg.world(), cfg.region()) != region) return; }
                pool.submit(() -> reply(c, rid, call(rest, 3000)));
            }
            case NodeMain.EDIT -> {
                b.i64();
                b.i32();
                int n = b.i32();
                if (n < 2 || n > 100 || n % 2 != 0 || !c.allow("edit", 250)) { reply(c, rid, new Buf().i64(0).done()); return; }
                for (int i = 0; i < n; i += 2) { int pos = b.i32(), op = b.i32(); if (pos < 0 || pos >= cfg.world() * cfg.world() || op < 0 || op > Rules.GIFT) return; }
                pool.submit(() -> note(c, rid, call(rest, 10000), -1));
            }
            case NodeMain.CANCEL -> {
                b.i64();
                long target = b.num();
                if (c.allow("edit", 250)) pool.submit(() -> note(c, rid, call(rest, 10000), target));
                else reply(c, rid, new Buf().i64(0).done());
            }
            case NodeMain.HISTORY -> reply(c, rid, history);
            case FIND -> {
                int want = b.u8(), pos = b.i32();
                if (want > Wish.TREES || pos < 0 || pos >= cfg.world() * cfg.world()) return;
                Desk.Job j = c.allow("find", 500) ? desk.ask(new Wish(want, pos)) : null;
                reply(c, rid, j == null ? null : new Buf().num(j.id).done());
            }
            case FOUND -> reply(c, rid, progress(desk.job(b.num())));
            case STOP -> { Desk.Job j = desk.job(b.num()); if (j != null) j.stop(); reply(c, rid, null); }
            case KILL -> {
                int s = b.i32();
                boolean ok = s >= 0 && s < servers.length && kill(s);
                reply(c, rid, new byte[]{(byte) (ok ? 1 : 0)});
            }
            case VERIFY -> { if (c.allow("verify", 2000)) pool.submit(() -> reply(c, rid, verify())); else reply(c, rid, null); }
            default -> {}
        }
    }

    private void reply(Web.Client c, long rid, byte[] d) { c.send(new Buf().num(rid).bytes(d == null ? new byte[0] : d).done()); }

    private void note(Web.Client c, long rid, byte[] d, long canceled) {
        if (d != null) { long i = new Buf(d).i64(); if (i > 0) acked.put(canceled < 0 ? i : canceled, canceled < 0); }
        reply(c, rid, d);
    }

    /** 답한 수정이 서버들에 그대로 있는지 센다. 화면의 "사라진 수정"은 이 값이다. */
    private void audit() {
        var before = new HashMap<>(acked);
        byte[] h = call(new byte[]{NodeMain.HISTORY}, 3000);
        if (h == null) return;
        Buf b = new Buf(h);
        long version = b.num();
        TreeMap<Long, Meta.Edit> live = new TreeMap<>(), old = new TreeMap<>();
        Meta.loadEdits(b, live);
        Meta.loadEdits(b, old);
        if (before.keySet().stream().anyMatch(i -> i > version)) return; // 아직 다 따라잡지 못한 서버의 답
        lost = (int) before.entrySet().stream().filter(e -> (live.containsKey(e.getKey()) || old.containsKey(e.getKey())) != e.getValue()).count();
        history = h;
        // 굳힌 만큼 미리 따라가 두면 오래 켜 둔 뒤에도 비교와 찾기가 늦어지지 않는다
        Brief p = servers[current].brief;
        if (p != null && live.values().stream().noneMatch(e -> e.tick() <= p.discard)) folded(old, p.discard);
    }

    private synchronized boolean kill(int s) {
        Server x = servers[s];
        long t = System.currentTimeMillis();
        if (!x.p.isAlive() || t - lastKill < 150) return false;
        lastKill = t;
        x.p.destroyForcibly();
        x.backAt = t + RESTART_MS;
        kills++;
        lastStop = 0;
        return true;
    }

    // ---------- 확인 ----------
    /**
     * 서버들이 가진 세계를, 고친 기록만 갖고 따로 돌린 세계와 칸마다 비교한다.
     * 비교하는 쪽은 서버의 상태를 전혀 읽지 않는다.
     */
    private byte[] verify() {
        synchronized (verifyLock) { return compare(); }
    }
    /** 몇 초 걸리므로 서버를 켜고 끄는 일과 잠금을 나눈다. 함께 쓰면 비교하는 동안 화면의 상태와 끄기 단추가 멈춘다. */
    private final Object verifyLock = new Object();
    private byte[] compare() {
        for (int tries = 0; tries < 6; tries++) {
            int s = pick(-1);
            Brief p = s < 0 ? null : servers[s].brief;
            if (p == null || p.settled < 0 || p.settledVersion != p.version) { sleep(200); continue; }
            byte[] h = call(new byte[]{NodeMain.HISTORY}, 3000);
            if (h == null) continue;
            Buf b = new Buf(h);
            if (b.num() != p.version) continue;
            TreeMap<Long, Meta.Edit> live = new TreeMap<>(), old = new TreeMap<>();
            Meta.loadEdits(b, live);
            Meta.loadEdits(b, old);
            int tick = p.settled, bad = 0;
            long[] got = new long[cfg.world() * cfg.world()];
            boolean ok = true;
            for (int r = 0; r < cfg.regions() && ok; r++) {
                byte[] d = call(new Buf().u8(NodeMain.VIEW).num(r).u8(0).num(tick).num(tick).bool(true).bool(false).done(), 2000);
                if (d == null) { ok = false; break; }
                Buf q = new Buf(d);
                q.num();
                ok = q.num() == p.version;
                q.num(); q.num(); q.bool();
                for (int n = q.i32(); n-- > 0; ) { int pos = q.i32(); got[pos] = q.i64(); }
            }
            if (!ok) continue;
            long t0 = System.nanoTime();
            Reference ref = folded(old, p.discard);
            for (Meta.Edit e : live.values()) ref.add(Meta.eventsOf(e));
            ref.run(tick);
            for (int i = 0; i < got.length; i++) if (got[i] != ref.tiles[i]) bad++;
            return new Buf().num(tick).num(got.length).num(bad).num(ref.executed).num((System.nanoTime() - t0) / 1_000_000).num(live.size() + old.size()).num(p.version).done();
        }
        return null;
    }

    private final Object pastLock = new Object();
    private Reference past;
    private final Set<Long> pastEdits = new HashSet<>();
    /** 굳힌 과거까지 따로 돌린 세계의 사본. 굳힌 과거는 더 바뀌지 않으므로 거기까지 돌린 것은 다음에 이어서 쓴다. */
    private Reference folded(SortedMap<Long, Meta.Edit> old, int discard) {
        synchronized (pastLock) {
            if (past == null || old.values().stream().anyMatch(e -> e.tick() <= past.tick && !pastEdits.contains(e.index()))) { past = new Reference(rules); pastEdits.clear(); }
            for (Meta.Edit e : old.values()) if (pastEdits.add(e.index())) past.add(Meta.eventsOf(e));
            if (discard > past.tick) past.run(discard);
            return past.copy();
        }
    }

    /** 찾기를 시작할 때의 기록. 서버의 세계는 읽지 않는다. */
    private Desk.Moment moment() {
        for (int tries = 0; tries < 20; tries++) {
            int s = pick(-1);
            Brief p = s < 0 ? null : servers[s].brief;
            byte[] h = p == null || p.settled < 0 || p.settledVersion != p.version ? null : call(new byte[]{NodeMain.HISTORY}, 3000);
            if (h != null) {
                Buf b = new Buf(h);
                TreeMap<Long, Meta.Edit> live = new TreeMap<>(), old = new TreeMap<>();
                if (b.num() == p.version) {
                    Meta.loadEdits(b, live);
                    Meta.loadEdits(b, old);
                    return new Desk.Moment(p.settled, p.version, p.discard, p.horizon, live.values(), old.values(), folded(old, p.discard));
                }
            }
            sleep(200);
        }
        return null;
    }

    /** 찾기의 진행: 상태, 시간, 본 후보 수, 원래 점수, 지금까지 찾은 답, 방금 본 후보의 칸 */
    private byte[] progress(Desk.Job j) {
        if (j == null) return null;
        Buf b = new Buf().num(j.state.ordinal());
        var s = j.search;
        var m = j.at;
        if (s == null || m == null) return b.done();
        b.num(m.tick()).num(m.version()).num(Math.min(Desk.SEARCH_MS, (System.nanoTime() - s.began) / 1_000_000)).num(Desk.SEARCH_MS).num(s.count).num(s.before);
        List<Finder.Found> l = s.answers(4);
        b.num(l.size());
        for (Finder.Found f : l) b.num(f.tick()).num(f.pos()).num(f.op()).i64(f.luck()).num(f.score()).num(f.changed());
        int[] seen = s.seen();
        b.num(seen.length);
        for (int p : seen) b.num(p);
        return b.done();
    }

    // ---------- 상태 ----------
    private void beat() throws IOException {
        long t = System.currentTimeMillis();
        synchronized (this) {
            for (int i = 0; i < servers.length; i++) {
                Server s = servers[i];
                if (s.p.isAlive()) continue;
                if (s.backAt == 0) s.backAt = t + 1000;
                if (t >= s.backAt) spawn(i);
            }
        }
        int k = pick(-1);
        Brief b = k < 0 ? null : servers[k].brief;
        long tick = b == null ? -1 : b.settled;
        if (tick > seenTick || b != null && b.settledVersion != seenVersion) {
            if (kills > 0 && movedAt > 0 && t - lastKill < 5000) lastStop = Math.max(lastStop, t - movedAt);
            movedAt = t;
            seenTick = tick;
            seenVersion = b.settledVersion;
        }
        if (clients.isEmpty()) return;
        if (!auditing && t - auditAt > 1000) { auditing = true; auditAt = t; pool.submit(() -> { try { audit(); } finally { auditing = false; } }); }
        StringBuilder j = new StringBuilder("{");
        if (b != null) {
            j.append("\"now\":").append(b.now).append(",\"settled\":").append(b.settled).append(",\"version\":").append(b.version).append(",\"settledVersion\":").append(b.settledVersion)
                .append(",\"horizon\":").append(Math.max(b.horizon, 0)).append(",\"base\":").append(b.discard).append(",\"leader\":").append(b.leader).append(",\"term\":").append(b.term).append(",\"commit\":").append(b.commit)
                .append(",\"assign\":").append(Arrays.deepToString(b.assign)).append(",\"trusted\":").append(Arrays.deepToString(b.trusted)).append(',');
        }
        j.append("\"servers\":[");
        for (int i = 0; i < servers.length; i++) {
            Server s = servers[i];
            Brief x = s.brief;
            j.append(i > 0 ? "," : "").append("{\"up\":").append(s.p.isAlive() && x != null).append(",\"back\":").append(s.backAt == 0 ? 0 : Math.max(0, s.backAt - t))
                .append(",\"events\":").append(x == null ? 0 : x.events).append(",\"executed\":").append(x == null ? 0 : x.executed).append(",\"regions\":").append(x == null ? 0 : x.regions).append('}');
        }
        j.append("],\"kills\":").append(kills).append(",\"acked\":").append(acked.size()).append(",\"lost\":").append(lost).append(",\"stop\":").append(lastStop).append(",\"viewers\":").append(clients.size()).append(",\"up\":").append(t - bootAt).append('}');
        String text = j.toString();
        for (Web.Client c : clients) c.text(text);
    }
}
