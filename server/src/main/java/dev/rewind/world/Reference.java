package dev.rewind.world;

import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 기준 프로그램. 이력도 구역도 없이 순서대로 돌리기만 한다. 다른 모든 방식의 정답이다.
 * 짧게 유지해서 눈으로 맞는지 볼 수 있어야 한다.
 */
public final class Reference implements Rules.View {
    private final Rules rules;
    private final int size;
    public final long[] tiles;
    public final PriorityQueue<Ev> queue = new PriorityQueue<>((a, b) -> Ev.cmp(a.t, a.id, b.t, b.id));
    private final Rules.Out out = new Rules.Out();
    private int here;
    public long executed;
    public int tick;

    public Reference(Rules rules) {
        this.rules = rules;
        this.size = rules.map.size;
        this.tiles = new long[size * size];
        rules.genesis(new Rules.Start() {
            public void tile(int pos, long v) { tiles[pos] = v; }
            public void event(Ev e) { queue.add(e); }
        });
    }

    private Reference(Reference o) {
        rules = o.rules; size = o.size; tiles = o.tiles.clone(); queue.addAll(o.queue); tick = o.tick;
    }
    /** 저장된 그림에서 시작한다. tiles는 (칸, 값)의 목록 */
    public Reference(Rules rules, int tick, List<long[]> tiles, List<Ev> events) {
        this.rules = rules; size = rules.map.size; this.tick = tick; this.tiles = new long[size * size];
        for (long[] t : tiles) this.tiles[(int) t[0]] = t[1];
        queue.addAll(events);
    }
    /** 지금 상태의 사본. 수정 시점부터 다시 돌리는 방식의 출발점으로 쓴다. */
    public Reference copy() { return new Reference(this); }

    public void add(List<Ev> commands) { queue.addAll(commands); }

    /** 틱 until까지(포함) 실행한다. */
    public Reference run(int until) {
        while (!queue.isEmpty() && queue.peek().t <= until) {
            Ev e = queue.poll();
            here = e.pos;
            rules.run(e, this, out);
            if (out.wrote) tiles[e.pos] = out.val;
            queue.addAll(out.evs);
            executed++;
        }
        tick = until;
        return this;
    }

    @Override public long at(int dx, int dy) {
        int x = here % size + dx, y = here / size + dy;
        return x < 0 || y < 0 || x >= size || y >= size ? Tile.ROCK : tiles[y * size + x];
    }

    /** 칸과 아직 도착하지 않은 사건 전부의 지문 */
    public long digest() {
        long d = 0;
        for (int p = 0; p < tiles.length; p++) if (tiles[p] != 0) d += Hash.of(p, tiles[p], 3);
        for (Ev e : queue) if (e.type != Ev.COMMAND) d += e.digest();
        return d;
    }

    /** 구역별 지문. 어느 구역이 틀렸는지 짚을 때 쓴다. */
    public long[] digests(int region) {
        long[] d = new long[size / region * (size / region)];
        for (int p = 0; p < tiles.length; p++) if (tiles[p] != 0) d[p / size / region * (size / region) + p % size / region] += Hash.of(p, tiles[p], 3);
        for (Ev e : queue) if (e.type != Ev.COMMAND) d[e.pos / size / region * (size / region) + e.pos % size / region] += e.digest();
        return d;
    }

    public String summary() {
        int[] k = new int[8];
        for (long v : tiles) k[Tile.kind(v)]++;
        long people = queue.stream().filter(e -> e.type == Ev.RESIDENT).count();
        return "틱 " + tick + " 주민 " + people + " 마을 " + k[Tile.CENTER] + " 집 " + k[Tile.HOUSE] + " 밭 " + k[Tile.FIELD]
            + " 나무 " + k[Tile.TREE] + " 불 " + k[Tile.FIRE] + " 재 " + k[Tile.ASH] + " 사건 " + executed;
    }
}
