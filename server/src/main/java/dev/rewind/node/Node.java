package dev.rewind.node;

import dev.rewind.net.Buf;
import dev.rewind.raft.Raft;
import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.util.*;

/**
 * 서버 한 대. 스레드도 시계도 소켓도 갖지 않는다. 밖에서 receive, timer, work를 불러 주는 대로만 움직인다.
 * 그래서 실제 서버와 가상 시계 시험이 똑같은 코드를 쓴다.
 */
public final class Node implements Raft.Host {
    public interface Env {
        long now();
        void send(int to, byte[] msg);
        long random();
    }
    /** 요청의 결과를 받는 곳. index가 양수면 확정 번호, 음수면 거절, 0이면 시간 초과 */
    public interface Answer { void done(long index); }

    private static final int RAFT = 0, SUB = 1, NOT_READY = 2, FULL = 3, DELTA = 4, ACK = 5, REPORT = 6, STATUS = 7, PROPOSE = 8, IMG = 9, IMG_REQ = 10, ASK = 11, REPLY = 12, WAKE = 13;
    private static final int SLICE = 3000, SRC_TIMEOUT = 300, KEEPALIVE = 60, REPORT_EVERY = 30, STATUS_EVERY = 40;

    public final int id;
    final Config cfg;
    private final Env env;
    private final Disk disk;
    private final Rules rules;
    public final Meta meta;
    public Raft raft;
    private final TreeMap<Integer, Host> hosts = new TreeMap<>();
    private final Map<Integer, byte[][]> images = new TreeMap<>(); // 틱 -> 구역별 그림
    private long uids;

    // 지도자가 알려 준 것
    public int nowTick, settled = -1;
    private int savedNow;
    public long settledVersion;
    private int leaderTick;
    private long nowAt, statusTerm;
    /** 지도자가 마지막으로 알려 준 회차 */
    private long knownRound;
    /** 지금 믿고 물어볼 수 있는 구역들: 구역 -> 서버들 */
    public Map<Integer, List<Integer>> trusted = new HashMap<>();

    // 지도자일 때 쓰는 것
    private final Map<Long, Settle.Report> reports = new HashMap<>();
    private final Map<Long, Long> reportAt = new HashMap<>();
    private final long[] heard;
    private final int[] imagesOn;
    /** 지금 회차. 의심이 새로 생길 때마다 오르고, 이 회차를 알고 만든 보고만 확정에 쓴다. */
    private long round, rounds;
    private final Set<Long> seenDoubts = new HashSet<>();
    private long leadSince = -1, nextStatus, nextPlan, plannedAt = -1;
    private final TreeMap<Long, Integer> touched = new TreeMap<>();
    private final Set<Long> proposed = new HashSet<>();

    // 화면 쪽 요청
    private static final class Ask { byte[] msg; long sent = -1, until; Answer answer; }
    private final Map<Long, Ask> asks = new LinkedHashMap<>();
    public interface Reply { void done(byte[] data); }
    private record Query(Reply reply, long until) {}
    private final Map<Long, Query> queries = new HashMap<>();
    private long queryIds;

    private final ArrayDeque<byte[]> self = new ArrayDeque<>();
    /**
     * 내가 아직 모르는 수정을 반영한 서버의 소식. 그 수정이 나에게도 확정될 때까지 넣지 않는다.
     * 먼저 넣으면 옛 판이라고 말하면서 새 수정의 영향이 섞인 세계를 보여 주게 된다.
     */
    private record Early(int from, long version, byte[] msg) {}
    private final ArrayDeque<Early> early = new ArrayDeque<>();
    private long nextReport, nextImageAsk;
    /** 시험에서 확정된 기록을 엿본다. */
    public java.util.function.BiConsumer<Long, byte[]> onApply;
    /** 시험에서만 끈다. */
    public static boolean twoStepFold = true, resyncOnGap = true, spreadDoubt = true, waitForVersion = true;
    /** 지금까지 사건을 실행한 수(다시 실행 포함) */
    public long executed;

    static final class Source { int server = -1; long session, recv, acked, at; boolean synced; int progress, tries; }
    static final class Subscriber {
        int server, region, count, low = Integer.MAX_VALUE, progress = -2;
        int told;
        long session, sent, at, acked;
        Buf ops = new Buf();
        final ArrayDeque<long[]> late = new ArrayDeque<>();
    }
    final class Host implements Region.Port {
        final int region;
        /** 확인받은 상태의 이름표. 확인되지 않은 내용이 섞이면 바꿔서, 앞서 받은 확인을 무효로 만든다. */
        long uid = ++uids;
        final Region eng;
        final Source[] src = new Source[8];
        final List<Subscriber> subs = new ArrayList<>();
        /** 지도자가 한 번이라도 믿을 수 있다고 확인했는가 */
        boolean ready;
        int finalAt;
        /**
         * 지도자에게 "여기까지는 할 일이 없다"고 알린 가장 뒤 틱. 내가 새 의심을 만들 때만 지운다.
         * 옆에서 받은 의심은 지도자가 이미 알 수 있고, 그러면 회차가 다시 오르지 않아 앞서 알린 것이 여전히 쓰인다.
         */
        int claimed;
        /**
         * 의심. 소식을 다른 서버에서 받기로 바꾸면 이미 끝났다고 알린 과거가 잠시 달라질 수 있다.
         * 그때 의심 하나를 만들어 소식과 함께 옆으로 퍼뜨린다. 받은 구역은 앞서 받은 확인을 버리고,
         * 처음 보는 의심을 안 지도자는 회차를 올려 그 뒤에 만든 보고로만 다시 확정한다.
         */
        final List<Long> doubts = new ArrayList<>();
        final long born = env.now();

        Host(int region, Region.Image im) {
            this.region = region;
            eng = new Region(rules, region, cfg.region(), this);
            eng.restore(im);
            for (int d = 0; d < 8; d++) if (eng.neighbor(d) >= 0) src[d] = new Source();
            for (Meta.Edit e : meta.edits.values()) for (Ev v : e.events()) if (eng.owns(v.pos)) eng.arrive(v, -2);
        }
        public void event(int to, Ev e, boolean add) {
            for (Subscriber s : subs) if (s.region == to) { s.ops.u8(add ? 0 : 1); Wire.ev(s.ops, e); s.count++; s.low = Math.min(s.low, e.t); }
        }
        public void tile(int to, int pos, int t, long tid, long val, boolean present, Ev.Cause why) {
            for (Subscriber s : subs) if (s.region == to) {
                s.ops.u8(present ? 2 : 3).num(pos).num(t).i64(tid);
                if (present) s.ops.i64(val);
                else { s.ops.bool(why != null); if (why != null) s.ops.num(why.t()).i64(why.id()).num(why.pos()); }
                s.count++;
                s.low = Math.min(s.low, t);
            }
        }
        void doubt(long d) {
            if (doubts.contains(d)) return;
            doubts.add(d);
            uid = ++uids;
            ready = false;
            finalAt = 0;
        }
        boolean fed() { for (Source s : src) if (s != null && !s.synced) return false; return true; }
        int limit() {
            int lim = nowTick;
            for (Source s : src) if (s != null && s.progress < Integer.MAX_VALUE - cfg.ahead()) lim = Math.min(lim, s.progress + cfg.ahead());
            return lim;
        }
        boolean canRun() { return (ready || fed()) && eng.pending() <= limit(); }
    }

    public Node(int id, Config cfg, Rules rules, Env env, Disk disk) {
        this.id = id; this.cfg = cfg; this.rules = rules; this.env = env; this.disk = disk;
        uids = env.random() & 0x7fffffffffff0000L;
        meta = new Meta(cfg.regions());
        heard = new long[cfg.servers()];
        imagesOn = new int[cfg.servers()];
        byte[] was = disk.read("now");
        nowTick = Math.max(cfg.start(), was == null ? 0 : (int) new Buf(was).num());
        nowAt = env.now();
        for (String f : disk.list()) if (f.startsWith("img-")) {
            String[] p = f.split("-");
            byte[] d = disk.read(f);
            if (d != null) images.computeIfAbsent(Integer.parseInt(p[1]), k -> new byte[cfg.regions()][])[Integer.parseInt(p[2])] = d;
        }
        raft = new Raft(id, cfg.servers(), disk, this, new Random(env.random()), env.now());
    }

    // ---------- 확정된 기록 ----------
    public void send(int to, byte[] msg) { env.send(to, new Buf().u8(RAFT).raw(msg, 0, msg.length).done()); }

    public void restore(long index, byte[] snapshot) {
        meta.load(snapshot);
        hosts.clear(); // 건너뛴 기록이 있으니 처음부터 다시 세운다
        // 건너뛴 기록 중에는 이미 취소된 수정도 있어 틱을 모른다. 그 사이에 걸친 보고는 확정으로 세지 않는다
        touched.put(meta.version, 0);
        nowTick = Math.max(nowTick, meta.discard);
        for (Meta.Edit e : meta.edits.values()) nowTick = Math.max(nowTick, e.tick());
        settleAsks();
        self.add(new byte[]{WAKE});
    }

    public void apply(long index, byte[] data) {
        if (onApply != null) onApply.accept(index, data);
        meta.apply(index, data, new Meta.Effects() {
            public void added(Meta.Edit e) {
                touched.put(index, e.tick());
                nowTick = Math.max(nowTick, e.tick());
                for (Host h : hosts.values()) for (Ev v : e.events()) if (h.eng.owns(v.pos)) h.eng.arrive(v, -2);
            }
            public void removed(Meta.Edit e) {
                touched.put(index, e.tick());
                for (Host h : hosts.values()) for (Ev v : e.events()) if (h.eng.owns(v.pos)) h.eng.withdraw(v, -2);
            }
            public void assigned() {}
            public void horizon(int h) { if (!twoStepFold) foldTo(h); }
            public void discarded(int h) { if (twoStepFold) foldTo(h); }
        });
        settleAsks();
        self.add(new byte[]{WAKE});
    }

    private void foldTo(int h) {
        for (Iterator<Host> it = hosts.values().iterator(); it.hasNext(); ) {
            Host x = it.next();
            if (x.finalAt == h || !twoStepFold && x.eng.pending() > h) x.eng.fold(h);
            else it.remove(); // h까지 끝냈다는 확인이 없으면 h의 그림에서 다시 시작한다
        }
    }

    // ---------- 시간 ----------
    public void timer() {
        long t = env.now();
        boolean led = raft.isLeader();
        raft.tick(t);
        if (raft.isLeader() && (!led || leadSince < 0)) startLeading(t);
        if (!raft.isLeader()) leadSince = -1;
        // 지도자의 시계를 따라가되, 소식이 끊기면 조금만 앞서간다. 지도자가 바뀌어 새 시계가 느리면 멈춰서 기다린다
        if (raft.isLeader()) {
            while (t - nowAt >= cfg.tickMs()) { nowTick++; nowAt += cfg.tickMs(); }
        } else nowTick = Math.max(nowTick, leaderTick + (int) (Math.min(t - nowAt, 400) / cfg.tickMs()));
        // 모두 꺼졌다 켜지면 남는 것은 기록과 그림뿐이라, 어디까지 갔는지 적어 두지 않으면 마을의 시간이 굳힌 때로 돌아간다.
        // 세계는 기록만으로 정해지므로 이 값이 틀려도 결과는 틀리지 않는다. 그래서 가끔만 쓴다
        if (nowTick >= savedNow + 50) { savedNow = nowTick; disk.replace("now", new Buf().num(nowTick).done()); }
        if (raft.applied == raft.commit) reconcile();
        for (Host h : hosts.values()) {
            feedIn(h, t);
            for (Iterator<Subscriber> it = h.subs.iterator(); it.hasNext(); ) {
                Subscriber s = it.next();
                // 받았다는 답이 온 것도 잠시 더 갖고 있는다. 받은 쪽의 보고가 지도자에게 늦게 가면 그 사이가 비어 보인다
                while (!s.late.isEmpty() && s.late.peek()[0] <= s.acked && t - s.late.peek()[2] > 150) s.late.poll();
                if (!s.late.isEmpty() && t - s.late.peek()[2] > 1500) it.remove(); // 상대가 죽었거나 갈아탔다
                else if (t - s.at >= KEEPALIVE || s.told < h.doubts.size()) flush(h, s);
            }
        }
        if (t >= nextReport) { nextReport = t + REPORT_EVERY; report(); }
        if (t >= nextImageAsk) { nextImageAsk = t + 200; askImages(); }
        if (raft.isLeader()) lead(t);
        for (var a : List.copyOf(asks.entrySet())) {
            Ask k = a.getValue();
            if (t > k.until) { asks.remove(a.getKey()); k.answer.done(0); }
            else if (raft.leader >= 0 && (k.sent < 0 || t - k.sent >= 250)) { k.sent = t; to(raft.leader, k.msg); }
        }
        if (!queries.isEmpty()) {
            List<Reply> late = new ArrayList<>();
            queries.values().removeIf(q -> { if (t > q.until) late.add(q.reply); return t > q.until; });
            for (Reply r : late) r.done(null);
        }
        if (raft.logSize() > 300 && raft.applied == raft.commit) raft.compact(meta.index, meta.save());
        drain();
    }

    /** 나에게 보내는 것은 지금 하던 일을 마친 뒤에 처리한다. 구역 목록을 도는 중에 목록이 바뀌지 않게 하려는 것이다. */
    private void to(int server, byte[] m) { if (server == id) self.add(m); else env.send(server, m); }
    private void drain() { for (byte[] m; (m = self.poll()) != null; ) handle(id, m); }
    public void receive(int from, byte[] msg) { handle(from, msg); drain(); }

    /** 배정과 실제로 맡고 있는 구역을 맞춘다. */
    private void reconcile() {
        for (Iterator<Host> it = hosts.values().iterator(); it.hasNext(); ) if (!mine(it.next().region)) it.remove();
        for (int r = 0; r < cfg.regions(); r++) if (mine(r) && !hosts.containsKey(r)) {
            Region.Image im = image(r, twoStepFold ? meta.discard : meta.horizon);
            if (im != null) hosts.put(r, new Host(r, im));
        }
    }

    private boolean mine(int region) { return has(meta.assign[region], id); }
    private static boolean has(int[] a, int v) { for (int x : a) if (x == v) return true; return false; }

    /** 계산 한 조각. 더 할 일이 있으면 true */
    public boolean work() {
        Host pick = null;
        for (Host h : hosts.values()) if (h.canRun() && (pick == null || h.eng.pending() < pick.eng.pending())) pick = h;
        if (pick == null) return false;
        long before = pick.eng.fresh + pick.eng.redone + pick.eng.undone;
        pick.eng.run(pick.limit(), SLICE);
        executed += pick.eng.fresh + pick.eng.redone + pick.eng.undone - before;
        for (Subscriber s : new ArrayList<>(pick.subs)) if (s.count > 0 || s.progress != pick.eng.pending() || s.told < pick.doubts.size()) flush(pick, s);
        drain();
        return true;
    }

    // ---------- 옆 구역의 소식 ----------
    private void feedIn(Host h, long t) {
        for (int d = 0; d < 8; d++) {
            Source s = h.src[d];
            if (s == null) continue;
            int[] c = meta.assign[h.eng.neighbor(d)];
            if (c.length == 0) continue;
            boolean bad = s.server < 0 || !has(c, s.server) || t - s.at > SRC_TIMEOUT;
            if (!bad) {
                if (s.recv != s.acked) { s.acked = s.recv; to(s.server, new Buf().u8(ACK).num(h.eng.neighbor(d)).num(h.region).i64(s.session).num(s.recv).done()); }
                continue;
            }
            // 내가 직접 맡고 있으면 그것을 먼저 쓰고, 안 되면 돌아가며 묻는다
            int k = s.tries++;
            subscribe(h, d, k == 0 && has(c, id) ? id : c[(k + h.region) % c.length], t);
        }
    }

    private void subscribe(Host h, int d, int server, long t) {
        Source s = h.src[d];
        s.server = server;
        s.session = env.random() >>> 1;
        s.recv = s.acked = 0;
        s.synced = false;
        s.at = t;
        to(server, new Buf().u8(SUB).num(h.eng.neighbor(d)).num(h.region).i64(s.session)
            .num(h.ready ? Math.min(h.eng.pending(), s.progress) : 0).num(h.eng.base).done());
    }

    private void flush(Host h, Subscriber s) {
        s.sent++;
        s.progress = h.eng.pending();
        s.at = env.now();
        s.late.add(new long[]{s.sent, s.count > 0 ? s.low : Integer.MAX_VALUE, s.at});
        Buf o = new Buf().u8(DELTA).num(h.region).num(s.region).i64(s.session).num(meta.version).num(s.sent).num(s.progress);
        writeDoubts(o, h, s.told);
        s.told = h.doubts.size();
        byte[] m = o.num(s.count).raw(s.ops.a, 0, s.ops.n).done();
        s.ops.n = 0;
        s.count = 0;
        s.low = Integer.MAX_VALUE;
        to(s.server, m);
    }

    private static void writeDoubts(Buf o, Host h, int from) {
        o.num(h.doubts.size() - from);
        for (long d : h.doubts.subList(from, h.doubts.size())) o.i64(d);
    }
    private static void readDoubts(Buf b, Host h) { for (int n = b.i32(); n-- > 0; ) h.doubt(b.i64()); }

    private Source sourceFor(int from, int region, int via, long session) {
        Host h = hosts.get(region);
        if (h == null) return null;
        int d = h.eng.slotOf(via);
        return d < 0 || h.src[d] == null || h.src[d].server != from || h.src[d].session != session ? null : h.src[d];
    }

    // ---------- 받기 ----------
    private void handle(int from, byte[] msg) {
        Buf b = new Buf(msg);
        long t = env.now();
        switch (b.u8()) {
            case RAFT -> raft.receive(from, b);
            case SUB -> {
                int region = b.i32(), who = b.i32();
                long session = b.i64();
                int need = b.i32(), base = b.i32();
                Host h = hosts.get(region);
                // 계산이 덜 된 내용을 주면, 받는 쪽이 멀쩡한 이력을 지웠다가 되살리느라 헛일을 한다. 상대가 아는 데까지는 따라잡고 준다
                if (h == null || !h.ready && h.eng.pending() < need || h.eng.base > base) { to(from, new Buf().u8(NOT_READY).num(region).num(who).i64(session).done()); return; }
                h.subs.removeIf(s -> s.server == from && s.region == who);
                Subscriber s = new Subscriber();
                s.server = from; s.region = who; s.session = session; s.at = t;
                s.progress = h.eng.pending();
                h.subs.add(s);
                Buf o = new Buf().u8(FULL).num(region).num(who).i64(session).num(meta.version).num(s.progress);
                writeDoubts(o, h, 0);
                s.told = h.doubts.size();
                Wire.feed(o, h.eng.feedFor(who));
                to(from, o.done());
            }
            case NOT_READY -> {
                int via = b.i32(), region = b.i32();
                Source s = sourceFor(from, region, via, b.i64());
                if (s != null) s.at = t - SRC_TIMEOUT + 40;
            }
            case FULL -> {
                int via = b.i32(), region = b.i32();
                Source s = sourceFor(from, region, via, b.i64());
                if (s == null || s.synced || hold(from, b.num(), msg, s, t)) return;
                int progress = b.i32();
                Host h = hosts.get(region);
                readDoubts(b, h);
                Region.Feed f = Wire.feed(b);
                if (f.base() > h.eng.base) { s.at = t - SRC_TIMEOUT + 40; return; }
                if (h.eng.adopt(via, f) < h.claimed && spreadDoubt) { h.doubt(env.random()); h.claimed = 0; }
                s.synced = true;
                s.tries = 0;
                s.at = t;
                s.progress = progress < 0 ? Integer.MAX_VALUE : progress;
            }
            case DELTA -> {
                int via = b.i32(), region = b.i32();
                Source s = sourceFor(from, region, via, b.i64());
                if (s == null || hold(from, b.num(), msg, s, t)) return;
                long seq = b.num();
                if (seq <= s.recv && s.synced) return;
                if (!s.synced || seq != s.recv + 1) {
                    // 중간이 비었다. 전체를 다시 받아 차이를 맞춘다
                    if (resyncOnGap || !s.synced) { subscribe(hosts.get(region), hosts.get(region).eng.slotOf(via), from, t); return; }
                }
                s.recv = seq;
                s.at = t;
                s.progress = b.i32();
                Host h = hosts.get(region);
                readDoubts(b, h);
                int slot = h.eng.slotOf(via);
                for (int n = b.i32(); n-- > 0; ) {
                    int k = b.u8();
                    if (k == 0) h.eng.arrive(Wire.ev(b), slot);
                    else if (k == 1) { Ev e = Wire.ev(b); if (resyncOnGap || h.eng.knows(e, slot)) h.eng.withdraw(e, slot); }
                    else { int pos = b.i32(), at = b.i32(); long who = b.i64(); if (k == 2) h.eng.neighborTile(pos, at, who, b.i64(), true, null); else h.eng.neighborTile(pos, at, who, 0, false, b.bool() ? new Ev.Cause(b.i32(), b.i64(), b.i32()) : null); }
                }
            }
            case WAKE -> {
                for (int n = early.size(); n-- > 0; ) {
                    Early e = early.poll();
                    if (e.version > meta.version) early.add(e); else handle(e.from, e.msg);
                }
            }
            case ACK -> {
                int region = b.i32(), who = b.i32();
                long session = b.i64(), seq = b.num();
                Host h = hosts.get(region);
                if (h != null) for (Subscriber s : h.subs) if (s.server == from && s.region == who && s.session == session)
                    s.acked = Math.max(s.acked, seq);
            }
            case REPORT -> {
                if (!raft.isLeader()) return;
                heard[from] = t;
                imagesOn[from] = b.i32();
                long saw = b.num();
                boolean news = false;
                for (int n = b.i32(); n-- > 0; ) news |= seenDoubts.add(b.i64());
                if (news) round = ++rounds;
                Set<Long> now = new HashSet<>();
                for (int n = b.i32(); n-- > 0; ) {
                    Settle.Report r = Settle.Report.read(b, saw);
                    reports.put(r.key(), r);
                    reportAt.put(r.key(), t);
                    now.add(r.key());
                }
                reports.values().removeIf(r -> r.server() == from && !now.contains(r.key()));
            }
            case STATUS -> status(from, b, t);
            case PROPOSE -> {
                if (!raft.isLeader() || raft.applied < raft.commit) return;
                int kind = b.u8();
                long req = b.i64();
                if (meta.requests.containsKey(req) || !proposed.add(req)) return;
                if (kind == Meta.CANCEL) { raft.propose(Meta.cancel(req, b.num())); return; }
                long luck = b.i64();
                int tick = b.i32();
                int[] spots = new int[b.i32()];
                for (int i = 0; i < spots.length; i++) spots[i] = b.i32();
                raft.propose(Meta.edit(req, luck, tick < 0 || tick > nowTick ? nowTick + 1 : tick, spots));
            }
            case IMG -> { int h = b.i32(), r = b.i32(); keep(h, r, b.bytes()); }
            case IMG_REQ -> {
                int h = b.i32(), r = b.i32();
                byte[] d = images.containsKey(h) ? images.get(h)[r] : null;
                if (d != null) to(from, new Buf().u8(IMG).num(h).num(r).bytes(d).done());
            }
            case ASK -> {
                long q = b.num();
                Host h = hosts.get(b.i32());
                byte[] a = h == null ? null : View.answer(h.eng, h.region, meta.version, h.ready, b);
                Buf o = new Buf().u8(REPLY).num(q).bool(a != null);
                if (a != null) o.raw(a, 0, a.length);
                to(from, o.done());
            }
            case REPLY -> {
                Query q = queries.remove(b.num());
                boolean ok = b.bool();
                if (q != null) q.reply.done(ok ? Arrays.copyOfRange(b.a, b.r, b.n) : null);
            }
            default -> {}
        }
    }

    private boolean hold(int from, long version, byte[] msg, Source s, long t) {
        if (version <= meta.version || !waitForVersion) return false;
        s.at = t;
        early.add(new Early(from, version, msg));
        return true;
    }

    private void status(int from, Buf b, long t) {
        long term = b.num();
        if (term < raft.term || term < statusTerm) return;
        statusTerm = term;
        int tick = b.i32();
        if (!raft.isLeader()) { leaderTick = tick; nowAt = t; }
        knownRound = b.num();
        boolean known = b.bool();
        if (!known) return;
        settled = b.i32();
        settledVersion = b.num();
        Map<Integer, List<Integer>> m = new HashMap<>();
        for (int n = b.i32(); n-- > 0; ) {
            int server = b.i32(), region = b.i32();
            long uid = b.i64();
            m.computeIfAbsent(region, k -> new ArrayList<>()).add(server);
            Host h = hosts.get(region);
            if (server != id || h == null || h.uid != uid) continue;
            h.ready = true;
            if (meta.horizon > meta.discard && settled >= meta.horizon && settledVersion >= meta.horizonVersion && h.finalAt != meta.horizon) {
                h.finalAt = meta.horizon;
                Buf o = new Buf();
                Wire.image(o, h.eng.image(meta.horizon));
                byte[] im = o.done();
                keep(meta.horizon, region, im);
                if (m.get(region).size() == 1) for (int s = 0; s < cfg.servers(); s++) if (s != id) to(s, new Buf().u8(IMG).num(meta.horizon).num(region).bytes(im).done());
            }
        }
        trusted = m;
    }

    // ---------- 그림 ----------
    private void keep(int h, int region, byte[] d) {
        if (h < meta.discard || h == 0) return;
        byte[][] a = images.computeIfAbsent(h, k -> new byte[cfg.regions()][]);
        if (a[region] != null) return;
        a[region] = d;
        disk.replace("img-" + h + "-" + region, d);
    }

    private boolean complete(int h) {
        byte[][] a = images.get(h);
        if (h == 0) return true;
        if (a == null) return false;
        for (byte[] d : a) if (d == null) return false;
        return true;
    }

    private Region.Image image(int region, int h) {
        if (h == 0) return Region.genesis(rules, region, cfg.region());
        byte[] d = images.containsKey(h) ? images.get(h)[region] : null;
        return d == null ? null : Wire.image(new Buf(d));
    }

    private void askImages() {
        int need = complete(meta.discard) ? meta.horizon : meta.discard;
        if (!complete(need)) {
            byte[][] a = images.get(need);
            for (int r = 0; r < cfg.regions(); r++) if (a == null || a[r] == null)
                for (int s = 0; s < cfg.servers(); s++) if (s != id) env.send(s, new Buf().u8(IMG_REQ).num(need).num(r).done());
        }
        if (complete(meta.discard)) for (Iterator<Integer> it = images.keySet().iterator(); it.hasNext(); ) {
            int h = it.next();
            if (h >= meta.discard) continue;
            it.remove();
            for (int r = 0; r < cfg.regions(); r++) disk.delete("img-" + h + "-" + r);
        }
    }

    // ---------- 보고 ----------
    private void report() {
        if (raft.leader < 0) return;
        Buf b = new Buf().u8(REPORT).num(complete(meta.horizon) ? meta.horizon : complete(meta.discard) ? meta.discard : -1);
        List<Integer> all = new ArrayList<>();
        for (int r = 0; r < cfg.regions(); r++) if (mine(r)) all.add(r);
        Set<Long> doubts = new LinkedHashSet<>();
        // 다 보내지 않아도 되지만, 두 보고 사이에 새로 안 것은 빠지면 안 되므로 넉넉히 보낸다
        for (Host h : hosts.values()) doubts.addAll(h.doubts.subList(Math.max(0, h.doubts.size() - 32), h.doubts.size()));
        b.num(knownRound).num(doubts.size());
        for (long d : doubts) b.i64(d);
        b.num(all.size());
        for (int r : all) {
            Host h = hosts.get(r);
            List<Settle.Src> srcs = new ArrayList<>();
            List<Settle.Sub> subs = new ArrayList<>();
            if (h != null) {
                for (int d = 0; d < 8; d++) if (h.src[d] != null) srcs.add(new Settle.Src(h.eng.neighbor(d), h.src[d].server, h.src[d].session, h.src[d].recv, h.src[d].synced));
                for (Subscriber s : h.subs) {
                    if (s.count > 0) flush(h, s);
                    subs.add(new Settle.Sub(s.server, s.region, s.session, s.sent, new ArrayList<>(s.late)));
                }
            }
            int p = h == null ? 0 : h.eng.pending();
            if (h != null) h.claimed = Math.max(h.claimed, p);
            new Settle.Report(id, r, h == null ? 0 : h.uid, knownRound, meta.version, h != null, p, srcs, subs).write(b);
        }
        to(raft.leader, b.done());
    }

    // ---------- 지도자의 일 ----------
    private void startLeading(long t) {
        leadSince = t;
        Arrays.fill(heard, t);
        Arrays.fill(imagesOn, -1);
        reports.clear();
        proposed.clear();
        seenDoubts.clear();
        // 앞선 지도자의 회차와 겹치지 않게 임기를 앞에 붙인다. 새 지도자는 자기 회차를 안 뒤에 만든 보고만 쓴다
        rounds = Math.max(rounds, raft.term << 20);
        round = ++rounds;
        plannedAt = -1;
        nowAt = Math.max(nowAt, t - cfg.tickMs());
    }

    private boolean alive(int s, long t) { return s == id || t - heard[s] < cfg.deadAfter(); }

    private void lead(long t) {
        if (raft.applied < raft.commit) return;
        List<Settle.Report> live = new ArrayList<>();
        int assigned = 0;
        for (int r = 0; r < cfg.regions(); r++) for (int s : meta.assign[r]) {
            assigned++;
            Settle.Report p = reports.get(Settle.Report.key(s, r));
            if (p != null && p.round() == round && alive(s, t)) live.add(p);
        }
        if (t >= nextStatus) {
            nextStatus = t + STATUS_EVERY;
            Settle.Result best = live.isEmpty() ? null : Settle.best(live, cfg.regions(), touched, Math.max(2, 100 / cfg.tickMs()), false);
            Buf b = new Buf().u8(STATUS).num(raft.term).num(nowTick).num(round).bool(best != null);
            if (best != null) {
                b.num(Math.min(best.tick(), nowTick)).num(best.version()).num(best.hosts().size());
                best.hosts().sort(Comparator.comparingInt(r -> rank(r.region(), r.server())));
                for (Settle.Report r : best.hosts()) b.num(r.server()).num(r.region()).i64(r.uid());
            }
            byte[] m = b.done();
            for (int s = 0; s < cfg.servers(); s++) to(s, m);
        }
        if (t < nextPlan || raft.last() > raft.applied) return;
        nextPlan = t + 100;
        if (plan(t)) return;
        if (assigned == 0 || live.size() < assigned) return;
        if (meta.horizon == meta.discard) {
            int h = (nowTick - cfg.window()) / cfg.foldEvery() * cfg.foldEvery();
            if (h <= meta.horizon) return;
            Settle.Result all = Settle.best(live, cfg.regions(), touched, 0, true);
            if (all != null && all.tick() >= h && all.version() == meta.version) raft.propose(Meta.horizon(h, meta.assignIndex, meta.version));
        } else {
            int have = 0;
            boolean every = true;
            for (int s = 0; s < cfg.servers(); s++) if (alive(s, t)) { if (imagesOn[s] == meta.horizon) have++; else every = false; }
            if (every && have * 2 > cfg.servers()) raft.propose(Meta.discard(meta.horizon));
        }
    }

    private int rank(int region, int server) {
        int[] a = meta.assign[region];
        for (int i = 0; i < a.length; i++) if (a[i] == server) return i;
        return a.length;
    }

    /** 죽은 서버의 자리를 채우고, 돌아온 서버에 일을 나눠 준다. 바꿀 것이 있으면 기록하고 true */
    private boolean plan(long t) {
        int n = cfg.servers();
        if (meta.assignIndex == 0) {
            int up = 0;
            for (int s = 0; s < n; s++) if (heard[s] > leadSince || s == id) up++;
            if (up < n && t - leadSince < 1500) return true;
        }
        int[][] a = new int[cfg.regions()][];
        int[] load = new int[n];
        boolean changed = false, moving = false;
        for (int r = 0; r < a.length; r++) {
            int[] keep = Arrays.stream(meta.assign[r]).filter(s -> alive(s, t)).toArray();
            changed |= keep.length != meta.assign[r].length;
            a[r] = keep;
            for (int s : keep) load[s]++;
        }
        for (int r = 0; r < a.length; r++) while (a[r].length < cfg.copies()) {
            int pick = -1;
            // 처음에는 이웃한 구역끼리 모은다. 화면에서 담당이 한눈에 보이고 서버 사이 소식도 준다
            if (meta.assignIndex == 0) { int f = r * n / a.length; pick = a[r].length == 0 ? f : (f + 1) % n; if (!alive(pick, t)) pick = -1; }
            if (pick < 0) for (int s = 0; s < n; s++) if (alive(s, t) && !has(a[r], s) && (pick < 0 || load[s] < load[pick])) pick = s;
            if (pick < 0) break;
            a[r] = Arrays.copyOf(a[r], a[r].length + 1);
            a[r][a[r].length - 1] = pick;
            load[pick]++;
            changed = true;
        }
        if (!changed) for (int r = 0; r < a.length; r++) if (a[r].length > cfg.copies()) {
            moving = true;
            boolean all = true;
            for (int s : a[r]) { List<Integer> ok = trusted.get(r); all &= ok != null && ok.contains(s); }
            if (!all) continue;
            int drop = a[r][0];
            for (int s : a[r]) if (load[s] > load[drop]) drop = s;
            int gone = drop;
            a[r] = Arrays.stream(a[r]).filter(s -> s != gone).toArray();
            load[gone]--;
            changed = true;
        }
        if (!changed && !moving) {
            int hi = -1, lo = -1;
            for (int s = 0; s < n; s++) if (alive(s, t)) { if (hi < 0 || load[s] > load[hi]) hi = s; if (lo < 0 || load[s] < load[lo]) lo = s; }
            if (load[hi] - load[lo] >= 2) {
                int from = -1;
                for (int r = a.length; r-- > 0; ) if (has(a[r], hi) && !has(a[r], lo) && (from < 0 || a[r][0] == hi || a[from][0] != hi)) from = r;
                if (from >= 0) {
                    // 새 서버가 다 따라잡을 때까지 원래 서버도 계속 맡는다
                    int[] w = new int[a[from].length + 1];
                    w[0] = lo;
                    System.arraycopy(a[from], 0, w, 1, a[from].length);
                    a[from] = w;
                    changed = true;
                }
            }
        }
        if (changed) raft.propose(Meta.assign(a));
        return changed;
    }

    // ---------- 화면 쪽 ----------
    /** tick이 -1이면 지금. spots는 (칸, 할 일)의 짝. 우연을 정하는 숫자는 요청 번호를 그대로 쓴다. */
    public void edit(long req, int tick, int[] spots, Answer a) { edit(req, req, tick, spots, a); }
    /** 미리 돌려 본 수정은 그때 쓴 luck을 그대로 보내야 같은 결과가 된다. */
    public void edit(long req, long luck, int tick, int[] spots, Answer a) {
        Buf b = new Buf().u8(PROPOSE).u8(Meta.EDIT).i64(req).i64(luck).num(tick).num(spots.length);
        for (int s : spots) b.num(s);
        ask(req, b.done(), a);
    }
    public void cancel(long req, long edit, Answer a) { ask(req, new Buf().u8(PROPOSE).u8(Meta.CANCEL).i64(req).num(edit).done(), a); }

    private void ask(long req, byte[] m, Answer a) {
        Ask k = new Ask();
        k.msg = m; k.answer = a; k.until = env.now() + 8000;
        asks.put(req, k);
        settleAsks();
    }

    private void settleAsks() {
        for (var a : List.copyOf(asks.entrySet())) {
            Long i = meta.requests.get(a.getKey());
            if (i != null) { asks.remove(a.getKey()); a.getValue().answer.done(i); }
        }
    }

    /** 입구에 주기적으로 알리는 것 */
    public byte[] brief() {
        Buf b = new Buf().num(nowTick).num(settled).num(settledVersion).num(meta.version).num(meta.horizon).num(meta.discard).num(raft.leader).num(raft.term).num(raft.commit).num(executed);
        long mem = 0;
        for (Host h : hosts.values()) mem += h.eng.eventCount();
        b.num(mem).num(hosts.size());
        for (int[] r : meta.assign) { b.num(r.length); for (int s : r) b.num(s); }
        for (int r = 0; r < cfg.regions(); r++) { List<Integer> l = trusted.getOrDefault(r, List.of()); b.num(l.size()); for (int s : l) b.num(s); }
        return b.done();
    }

    /** 구역 하나에 물어본다. 믿을 수 있는 서버가 없거나 답이 늦으면 null */
    public void query(int region, byte[] body, Reply r) {
        List<Integer> l = trusted.get(region);
        if (l == null || l.isEmpty()) { r.done(null); return; }
        long q = ++queryIds;
        queries.put(q, new Query(r, env.now() + 1500));
        to(l.contains(id) ? id : l.getFirst(), new Buf().u8(ASK).num(q).num(region).raw(body, 0, body.length).done());
    }

    // ---------- 시험용 ----------
    /** 안전장치 하나를 끈다. 시험이 정말 잡아내는지 볼 때만 쓴다. */
    public static void sabotage(String what) {
        switch (what) {
            case "none" -> {}
            case "majority" -> Raft.needMajority = false;
            case "sync" -> Raft.syncBeforeAck = false;
            case "inflight" -> Settle.countInFlight = false;
            case "fold" -> twoStepFold = false;
            case "resync" -> resyncOnGap = false;
            case "doubt" -> spreadDoubt = false;
            case "early" -> waitForVersion = false;
            default -> throw new IllegalArgumentException(what);
        }
    }

    public String describe() {
        StringBuilder b = new StringBuilder("서버 " + id + " 지금 " + nowTick + " 확정 " + settled + "/" + settledVersion + " 배정 " + Arrays.deepToString(meta.assign) + "\n");
        for (Host h : hosts.values()) {
            b.append("  구역 ").append(h.region).append(h.ready ? " 확인됨" : "").append(" 굳힘 ").append(h.eng.base).append(" 남은일 ").append(h.eng.pending()).append(" 한도 ").append(h.limit());
            for (int d = 0; d < 8; d++) if (h.src[d] != null) b.append(" <").append(h.eng.neighbor(d)).append('@').append(h.src[d].server).append(h.src[d].synced ? " " : " 끊김 ").append(h.src[d].recv).append("번 ").append(h.src[d].progress).append('>');
            b.append(" 보냄");
            for (Subscriber s : h.subs) b.append(" ").append(s.region).append('@').append(s.server).append(':').append(s.sent).append('-').append(s.late.size());
            b.append('\n');
        }
        return b.toString();
    }

    public Region engine(int region) { return hosts.containsKey(region) ? hosts.get(region).eng : null; }
    public boolean ready(int region) { return hosts.containsKey(region) && hosts.get(region).ready; }
}
