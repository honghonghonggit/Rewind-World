package dev.rewind.sim;

import dev.rewind.node.*;
import dev.rewind.world.*;

import java.util.*;

/**
 * 서버 여러 대와 네트워크, 디스크, 시계를 한 스레드 안에서 흉내 낸다.
 * 모든 우연이 시드 하나에서 나오므로 실패한 시험을 그대로 다시 볼 수 있다.
 */
final class World {
    final class Machine {
        final int id;
        final FakeDisk disk = new FakeDisk();
        Node node;
        boolean paused, awake;
        long freeAt, nextTimer;
        int life;
        final ArrayDeque<Object[]> inbox = new ArrayDeque<>();
        long doneBefore;
        Machine(int id) { this.id = id; }
        boolean up() { return node != null; }
    }
    private record Event(long at, long seq, Runnable run) {}

    final Config cfg;
    final Rules rules;
    final Random rnd;
    final Machine[] m;
    long now; // 마이크로초
    private long seq;
    private final PriorityQueue<Event> q = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.seq, b.seq));
    /** 연결이 끊긴 쌍 */
    final boolean[][] cut;
    double drop, reorder;
    private final long[][] lastArrive;
    /** 번호별 확정 기록. 서버마다 다른 내용을 확정하면 바로 실패다. */
    final TreeMap<Long, byte[]> truth = new TreeMap<>();
    String broken;

    World(Config cfg, Rules rules, long seed) {
        this.cfg = cfg; this.rules = rules; this.rnd = new Random(seed);
        int n = cfg.servers();
        m = new Machine[n];
        cut = new boolean[n][n];
        lastArrive = new long[n][n];
        for (int i = 0; i < n; i++) { m[i] = new Machine(i); boot(i); }
    }

    void at(long delay, Runnable r) { q.add(new Event(now + delay, seq++, r)); }

    void fail(String why) { if (broken == null) broken = String.format("%.3f초: %s", now / 1e6, why); }

    void boot(int i) {
        Machine x = m[i];
        if (x.up()) return;
        x.life++;
        x.inbox.clear();
        x.paused = false;
        int life = x.life;
        try {
            x.node = new Node(i, cfg, rules, new Node.Env() {
                public long now() { return now / 1000; }
                public long random() { return rnd.nextLong(); }
                public void send(int to, byte[] msg) { post(i, to, msg); }
            }, x.disk);
        } catch (RuntimeException e) { fail("서버 " + i + " 켜다가 " + e); throw e; }
        x.node.onApply = (index, data) -> {
            byte[] old = truth.putIfAbsent(index, data);
            if (old != null && !Arrays.equals(old, data)) fail("기록 " + index + "번이 서버마다 다름");
        };
        x.nextTimer = now;
        at(0, () -> wake(x, life));
    }

    void kill(int i) {
        Machine x = m[i];
        if (!x.up()) return;
        x.node = null;
        x.life++;
        x.inbox.clear();
        x.disk.crash(rnd);
    }

    void pause(int i, long us) {
        Machine x = m[i];
        if (!x.up() || x.paused) return;
        x.paused = true;
        int life = x.life;
        at(us, () -> { if (x.life == life) { x.paused = false; wake(x, life); } });
    }

    private void post(int from, int to, byte[] msg) {
        if (cut[from][to] || drop > 0 && rnd.nextDouble() < drop) return;
        long delay = 100 + rnd.nextInt(400) + (rnd.nextInt(50) == 0 ? rnd.nextInt(8000) : 0);
        long arrive = now + delay;
        if (reorder == 0 || rnd.nextDouble() >= reorder) arrive = Math.max(arrive, lastArrive[from][to] + 1);
        lastArrive[from][to] = Math.max(arrive, lastArrive[from][to]);
        at(arrive - now, () -> {
            Machine x = m[to];
            if (!x.up() || cut[from][to]) return;
            x.inbox.add(new Object[]{from, msg});
            if (!x.awake) wake(x, x.life);
        });
    }

    private void wake(Machine x, int life) {
        if (x.life != life || x.paused || !x.up()) return;
        if (x.freeAt > now) { if (!x.awake) { x.awake = true; at(x.freeAt - now, () -> { x.awake = false; wake(x, life); }); } return; }
        long cost = 0;
        try {
            for (int k = 0; k < 50 && !x.inbox.isEmpty(); k++) { Object[] g = x.inbox.poll(); x.node.receive((int) g[0], (byte[]) g[1]); cost += 5; }
            if (now >= x.nextTimer) { x.node.timer(); x.nextTimer = now + 5000; cost += 5; }
            long before = x.node.executed;
            boolean more = x.node.work();
            cost += x.node.executed - before; // 사건 하나에 1마이크로초
            x.freeAt = now + cost;
            x.awake = true;
            long next = more || !x.inbox.isEmpty() ? Math.max(cost, 1) : Math.max(cost, x.nextTimer - now);
            boolean idle = !more && x.inbox.isEmpty();
            int l = x.life;
            if (idle) { x.awake = false; at(next, () -> { if (!x.awake) wake(x, l); }); }
            else at(next, () -> { if (x.life == l) { x.awake = false; wake(x, l); } });
        } catch (RuntimeException e) {
            StackTraceElement[] st = e.getStackTrace();
            fail("서버 " + x.id + " 예외 " + e + " " + Arrays.toString(Arrays.copyOf(st, Math.min(6, st.length))));
        }
    }

    void run(long until) {
        while (broken == null && !q.isEmpty() && q.peek().at <= until) { Event e = q.poll(); now = e.at; e.run.run(); }
        now = Math.max(now, until);
    }

    void heal() {
        for (boolean[] c : cut) Arrays.fill(c, false);
        drop = reorder = 0;
        for (Machine x : m) { if (!x.up()) boot(x.id); else if (x.paused) { x.paused = false; wake(x, x.life); } }
    }
}
