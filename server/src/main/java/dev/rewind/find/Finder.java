package dev.rewind.find;

import dev.rewind.region.*;
import dev.rewind.world.*;

import java.util.*;

/**
 * "과거를 어떻게 고치면 바라는 지금이 될까"를 찾는다. 후보를 하나씩 실제로 따라가 보므로 어림이 아니라 그대로의 결과다.
 *
 * 후보는 바라는 곳에서 거꾸로 거슬러 올라가며 고른다. 그곳에서 일어난 일을 하나 잡고, 그 일을 만든 앞의 일이나 그 일이 읽은 칸에 마지막으로 쓴 일로
 * 계속 올라가다가 멈춘 곳을 조금 건드려 본다. 아무 데나 고르면 대부분 바라는 곳에 닿지도 않는다.
 */
public final class Finder {
    /** 찾은 답 하나. changed는 이 수정으로 지금 달라지는 칸 수 */
    public record Found(int tick, int pos, int op, long luck, int score, int changed) {
        public Ev command() { return Rules.commandEvent(tick, 1L << 40, 0, pos, op, luck); }
    }
    public enum Pick { ANYWHERE, BACKWARD }
    public enum Way { REPLAY_ALL, FOLLOW, NARROW_FIRST }

    /** 따라가 볼 사건 수의 한도. 이보다 넓게 퍼지면 미뤄 둔다. */
    static final int NARROW = 2000;
    private static final int DAY = Rules.DAY, KEEP = 80;

    private final Rules rules;
    private final int size;
    public final Region base;
    /** 하루마다의 세계 */
    private final TreeMap<Integer, Reference> days = new TreeMap<>();
    public final int until, oldest;

    /** base는 세계 전체를 한 구역으로 가진 이력이고 until까지 계산돼 있어야 한다. 찾는 동안 바꾸면 안 된다. */
    public Finder(Region base, Rules rules, int until, int oldest) {
        this.base = base; this.rules = rules; this.until = until; this.oldest = Math.max(oldest, base.base) + 2;
        size = rules.map.size;
        for (int t = this.oldest - 1; t < until; t += DAY) {
            Region.Image im = base.image(t);
            Reference r = new Reference(rules, t, im.tiles(), im.events());
            r.add(base.commandsAfter(t)); // 이미 있던 수정도 그대로 일어나야 한다
            days.put(t, r);
        }
    }

    /** 찾는 동안의 상태. 스레드 여럿이 함께 채운다. */
    public final class Search {
        public final Wish wish;
        public final int before;
        private final Pick pick;
        private final Way way;
        private final List<Ev> starts;
        /** 없애고 싶은 집이 지어진 틱 */
        private final int built;
        private final List<Found> best = new ArrayList<>();
        private final Set<Long> tried = new HashSet<>();
        private final List<Integer> seen = new ArrayList<>();
        public volatile int count, switched;
        public volatile long firstAt = -1;
        public final long began = System.nanoTime();
        volatile boolean stop;

        public Search(Wish wish, Pick pick, Way way) {
            this.wish = wish; this.pick = pick; this.way = way;
            before = wish.score(rules, p -> base.tileAfter(p, until));
            starts = starts();
            built = wish.kind() == Wish.NO_HOUSE ? Tile.born(base.tileAfter(wish.pos(), until)) : -1;
        }

        /** 거슬러 올라가기 시작할 일들 */
        private List<Ev> starts() {
            if (wish.kind() == Wish.NO_HOUSE) { Ev w = base.writerOf(wish.pos(), until); return w == null ? List.of() : List.of(w); }
            int far = wish.kind() == Wish.HOUSE ? 7 : wish.kind() == Wish.PEOPLE ? 6 : Wish.FAR;
            List<Ev> l = base.around(wish.pos(), far, Math.max(oldest, until - (wish.kind() == Wish.HOUSE ? 8 : 5) * DAY), until);
            l.removeIf(e -> e.type != Ev.RESIDENT && e.type != Ev.HOUSE && e.type != Ev.SEED && e.type != Ev.TREE);
            return l;
        }

        /** 서로 다른 답 n개. 자리와 때가 거의 같은 것은 하나만 남긴다. */
        public List<Found> answers(int n) {
            List<Found> l = new ArrayList<>();
            for (Found f : best()) {
                if (l.size() == n) break;
                if (l.stream().noneMatch(o -> rules.map.dist(o.pos, f.pos) <= 3 && Math.abs(o.tick - f.tick) <= 60)) l.add(f);
            }
            return l;
        }
        /** 지난번에 물은 뒤로 돌려 본 후보의 칸. 화면에 보여 줄 만큼만 */
        public synchronized int[] seen() { int[] a = seen.stream().mapToInt(Integer::intValue).toArray(); seen.clear(); return a; }

        /** 좋은 순서: 많이 이루어진 것, 그다음 다른 곳을 덜 바꾸는 것 */
        public synchronized List<Found> best() { return new ArrayList<>(best); }

        private synchronized void offer(Found f, boolean replayed) {
            count++;
            if (replayed) switched++;
            if (f.score <= before) return;
            if (firstAt < 0) firstAt = System.nanoTime();
            best.add(f);
            best.sort(Comparator.comparingInt((Found x) -> -x.score).thenComparingInt(Found::changed));
            if (best.size() > KEEP) best.removeLast();
        }
        private synchronized void miss() { count++; }
        private synchronized boolean fresh(Found f) {
            if (!tried.add((long) f.tick << 32 | (long) f.pos << 3 | f.op)) return false;
            if (seen.size() < 60) seen.add(f.pos);
            return true;
        }

        public void end() { stop = true; }

        /**
         * 스레드 하나가 할 일. deadline(System.nanoTime 기준)까지 후보를 시험한다.
         * 영향이 좁은 후보는 1만분의 몇 초면 끝나고, 온 세계로 퍼지는 후보는 수백 배 걸린다. 그래서 조금만 따라가 보고 넓게 퍼지는 것은 미뤄 뒀다가,
         * 좁은 것들에 쓴 시간만큼만 전부 돌리는 방식으로 하나씩 본다. 좁은 쪽이 답으로도 낫다. 바라는 곳 말고 다른 곳을 덜 바꾸기 때문이다.
         */
        public void work(long seed, long deadline, int most) {
            WhatIf f = new WhatIf(base, rules);
            Random rnd = new Random(seed);
            ArrayDeque<Found> wide = new ArrayDeque<>();
            long narrowNs = 0, wideNs = 0;
            while (!stop && count < most) {
                long t0 = System.nanoTime();
                if (t0 >= deadline) return;
                if (!wide.isEmpty() && wideNs <= narrowNs) {
                    replay(wide.poll());
                    wideNs += System.nanoTime() - t0;
                    continue;
                }
                Found c = propose(rnd);
                if (c != null && fresh(c)) {
                    if (way == Way.REPLAY_ALL) replay(c);
                    else if (way == Way.NARROW_FIRST && c.tick < built) { // 집이 그때 그대로 지어졌으면 그 뒤는 볼 것도 없다
                        if (!f.run(List.of(c.command()), built, NARROW)) { wide.add(c); }
                        else if (f.tile(wish.pos(), built) == base.tileAfter(wish.pos(), built)) miss();
                        else { replay(c); wideNs += System.nanoTime() - t0; continue; }
                    }
                    else if (f.run(List.of(c.command()), until, way == Way.FOLLOW ? Integer.MAX_VALUE : NARROW))
                        offer(new Found(c.tick, c.pos, c.op, c.luck, wish.score(rules, p -> f.tile(p, until)), f.changed()), false);
                    else if (wide.size() < 1000) wide.add(c);
                }
                narrowNs += System.nanoTime() - t0;
            }
        }

        private void replay(Found c) {
            Reference r = days.floorEntry(c.tick - 1).getValue().copy();
            r.add(List.of(c.command()));
            r.run(until);
            int n = 0;
            for (int p = 0; p < r.tiles.length; p++) if (r.tiles[p] != base.tileAfter(p, until)) n++;
            offer(new Found(c.tick, c.pos, c.op, c.luck, wish.score(rules, p -> r.tiles[p]), n), true);
        }

        // ---------- 후보 고르기 ----------
        private Found propose(Random rnd) {
            int t, p;
            if (pick == Pick.ANYWHERE || starts.isEmpty()) {
                t = oldest + rnd.nextInt(Math.max(1, until - DAY - oldest));
                int far = 40, x = wish.pos() % size + rnd.nextInt(2 * far + 1) - far, y = wish.pos() / size + rnd.nextInt(2 * far + 1) - far;
                if (x < 0 || y < 0 || x >= size || y >= size) return null;
                p = y * size + x;
            } else {
                List<Found> top;
                synchronized (this) { top = best.isEmpty() || rnd.nextInt(3) != 0 ? null : best(); }
                if (top == null && wish.yesNo() && rnd.nextBoolean()) return disturb(rnd);
                if (top != null) { // 이미 찾은 답 둘레를 조금씩 바꿔 본다
                    Found f = top.get(rnd.nextInt(Math.min(6, top.size())));
                    t = f.tick + rnd.nextInt(121) - 60;
                    p = near(rnd, f.pos, 2);
                } else {
                    Ev e = starts.get(rnd.nextInt(starts.size()));
                    for (int steps = 1 << rnd.nextInt(7); steps > 0; steps--) {
                        Ev up = back(rnd, e);
                        if (up == null || up.t < oldest) break;
                        e = up;
                    }
                    t = e.t - rnd.nextInt(6);
                    p = near(rnd, e.pos, rnd.nextInt(3));
                }
            }
            if (p < 0 || t < oldest || t > until - DAY || !wish.mayTouch(size, p)) return null;
            int op = effective(rnd, p, t);
            return op < 0 ? null : new Found(t, p, op, rnd.nextLong(), 0, 0);
        }

        /**
         * 집에 대한 소원의 지름길. 집을 없애려면 가까운 숲에 불을 내 번지게 하고, 집을 얻으려면 그 마을의 다른 집을 없애 새로 짓게 한다.
         * 원인을 거슬러 올라가기만 하면 그 집을 지은 먼 과거만 뒤지게 된다.
         */
        private Found disturb(Random rnd) {
            int from = Math.max(oldest, built), room = until - DAY - from;
            if (room <= 0) return null;
            int t = until - DAY - Math.min(rnd.nextInt(room), rnd.nextInt(room)), want = wish.kind() == Wish.HOUSE ? Tile.HOUSE : Tile.TREE;
            for (int k = 0; k < 60; k++) {
                int p = near(rnd, wish.pos(), Wish.FAR);
                if (p >= 0 && wish.mayTouch(size, p) && Tile.kind(base.tileAfter(p, t - 1)) == want)
                    return new Found(t, p, want == Tile.TREE || rnd.nextBoolean() ? Rules.STRIKE : Rules.CLEAR, rnd.nextLong(), 0, 0);
            }
            return null;
        }

        private int near(Random rnd, int pos, int far) {
            int x = pos % size + rnd.nextInt(2 * far + 1) - far, y = pos / size + rnd.nextInt(2 * far + 1) - far;
            return x < 0 || y < 0 || x >= size || y >= size ? -1 : y * size + x;
        }

        /** 이 일을 만든 앞의 일, 또는 이 일이 읽은 칸에 마지막으로 쓴 일 */
        private Ev back(Random rnd, Ev e) {
            if (e.reach >= 0 && rnd.nextInt(3) == 0) {
                int p = near(rnd, e.pos, e.reach);
                Ev w = p < 0 ? null : base.writerBefore(p, e.t, e.id);
                if (w != null) return w;
            }
            return base.parentOf(e);
        }
    }

    /** 그 순간 그 칸에 실제로 효과가 있는 일 하나. 없으면 -1 */
    private int effective(Random rnd, int p, int t) {
        int k = Tile.kind(base.tileAfter(p, t - 1));
        boolean walk = rules.map.walkable(p % size, p / size), site = rules.map.siteAt(p) >= 0;
        return switch (k) {
            case Tile.TREE, Tile.HOUSE -> rnd.nextBoolean() ? Rules.STRIKE : rnd.nextBoolean() ? Rules.CLEAR : Rules.PUT_ROCK;
            case Tile.CENTER -> Rules.GIFT;
            case Tile.FIELD, Tile.ROCK, Tile.FIRE -> site || !walk ? -1 : Rules.CLEAR;
            default -> site || !walk ? -1 : rules.map.grass(p) && !rules.map.reserved(p) && rnd.nextInt(3) > 0 ? Rules.PLANT : Rules.PUT_ROCK;
        };
    }
}
