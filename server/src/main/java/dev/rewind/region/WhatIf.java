package dev.rewind.region;

import dev.rewind.world.*;

import java.util.Arrays;
import java.util.List;

/**
 * "과거를 이렇게 고쳤다면 지금이 어떻게 달라졌을까"만 알아보는 계산기. 이력은 읽기만 하고 하나도 바꾸지 않는다.
 * 그래서 여러 스레드가 이력 하나를 함께 보며 서로 다른 수정을 동시에 시험할 수 있고, 되돌리는 일도 없다.
 *
 * 사건을 (틱, 행위자) 순서로 한 번만 훑으면서 "원래 세계와 값이 다른 칸"만 들고 간다.
 * 앞의 일이 모두 끝난 뒤에 뒤의 일을 보므로 같은 사건을 두 번 실행하지 않는다.
 */
public final class WhatIf implements Rules.View {
    private static final long SAME = Long.MIN_VALUE; // 칸 값으로는 나오지 않는 수
    /** 대기열에 든 사건을 어떻게 볼지. 표에 없으면 새로 생긴 사건이다. */
    private static final byte NEW = 0, LOOK = 1, GONE = 2;

    private final Region base;
    private final Rules rules;
    private final int world;
    private final Heap todo = new Heap();
    /** 원래 세계의 사건 중 대기열에 넣은 것. 이력은 여러 스레드가 함께 보므로 사건에 직접 표시하지 못하고 여기에 적는다. */
    private Ev[] known = new Ev[1 << 12];
    private byte[] how = new byte[1 << 12];
    private int knownCount;
    private final Rules.Out out = new Rules.Out();
    /** 지금 원래 세계와 다른 칸의 값. 같으면 SAME */
    private final long[] now;
    private int[] list = new int[1024];
    private final int[] where;
    private int count;
    private Ev cur;
    /** 실행하거나 없앤 사건 수 */
    public int work;

    /** base는 세계 전체를 한 구역으로 가진 이력이고, 이 물건을 쓰는 동안 바뀌면 안 된다. */
    public WhatIf(Region base, Rules rules) {
        this.base = base;
        this.rules = rules;
        world = rules.map.size;
        if (base.size != world) throw new IllegalArgumentException("세계 전체를 한 구역으로 가진 이력이 필요함");
        now = new long[world * world];
        Arrays.fill(now, SAME);
        where = new int[world * world];
    }

    @Override public long at(int dx, int dy) {
        int x = cur.pos % world + dx, y = cur.pos / world + dy;
        if (x < 0 || y < 0 || x >= world || y >= world) return Tile.ROCK;
        long v = now[y * world + x];
        return v != SAME ? v : base.before(y * world + x, cur.t, cur.id);
    }

    private void set(int pos, long v) {
        if (now[pos] == SAME) {
            if (v == SAME) return;
            if (count == list.length) list = Arrays.copyOf(list, count * 2);
            where[pos] = count;
            list[count++] = pos;
        } else if (v == SAME) {
            int last = list[--count];
            list[where[pos]] = last;
            where[last] = where[pos];
        }
        now[pos] = v;
    }

    private int slot(Ev e) {
        int m = known.length - 1, i = (int) ((e.id ^ e.t) * 0x9e3779b97f4a7c15L >>> 40) & m;
        while (known[i] != null && known[i] != e) i = i + 1 & m;
        return i;
    }

    private void push(Ev e, byte what) {
        int i = slot(e);
        if (known[i] == e) { if (what == GONE) how[i] = GONE; return; }
        known[i] = e;
        how[i] = what;
        todo.add(e);
        if (++knownCount * 2 > known.length) {
            Ev[] k = known;
            byte[] h = how;
            known = new Ev[k.length * 2];
            how = new byte[k.length * 2];
            for (int q = 0; q < k.length; q++) if (k[q] != null) { int z = slot(k[q]); known[z] = k[q]; how[z] = h[q]; }
        }
    }

    /** 수정들을 넣고 틱 until까지 따라간다. limit개를 넘게 봐야 하면 그만두고 false */
    public boolean run(List<Ev> commands, int until, int limit) {
        for (int i = 0; i < count; i++) now[list[i]] = SAME;
        count = 0;
        work = 0;
        todo.clear();
        if (knownCount > 0) Arrays.fill(known, null);
        knownCount = 0;
        for (Ev c : commands) todo.add(c);
        while (!todo.isEmpty() && todo.first() <= until) {
            if (work > limit) return false;
            step();
        }
        return true;
    }

    /**
     * 같은 틱, 같은 행위자의 일을 한꺼번에 본다. 없어진 도착과 새 도착이 같은 결과를 내면 거기서 끝난다.
     * 두 도착의 칸이 다를 수도 있으므로 먼저 실행하고 나서 쓴다. 쓰고 나서 실행하면 자기 순간의 일을 미리 읽는다.
     */
    private void step() {
        Ev old = null, fresh = null;
        Ev a = todo.poll();
        for (Ev e = a; e != null; e = next(a)) {
            int i = slot(e);
            byte what = known[i] == e ? how[i] : NEW;
            if (what != NEW) { if (old != null) throw twice(e); old = e; }
            if (what != GONE) { if (fresh != null) throw twice(e); fresh = e; }
        }
        work++;
        boolean wrote = false;
        List<Ev> outs = List.of();
        if (fresh != null) {
            cur = fresh;
            rules.run(fresh, this, out);
            wrote = out.wrote;
            outs = out.evs;
        }
        if (old != null && old.wrote && (fresh == null || fresh.pos != old.pos)) settle(old, false);
        if (fresh != null && (wrote || old != null && old.wrote && old.pos == fresh.pos)) settle(fresh, wrote);
        Ev[] before = old == null ? Ev.NONE : old.outs;
        for (Ev o : before) if (!has(outs, o)) push(o, GONE);
        for (Ev o : outs) if (!has(before, o)) todo.add(o);
    }

    private Ev next(Ev a) {
        Ev n = todo.peek();
        return n != null && n.t == a.t && n.id == a.id ? todo.poll() : null;
    }
    private static IllegalStateException twice(Ev e) { return new IllegalStateException("한 행위자가 같은 때 두 번 도착함: " + e); }

    /** 이 칸의 값이 정해졌다. 원래 세계와 다르면, 원래 세계가 이 칸을 다음에 쓸 때까지 이 칸을 읽는 사건을 다시 본다. */
    private void settle(Ev e, boolean wrote) {
        long v = wrote ? out.val : now[e.pos] != SAME ? now[e.pos] : base.before(e.pos, e.t, e.id), orig = base.after(e.pos, e.t, e.id);
        set(e.pos, v == orig ? SAME : v);
        if (v != orig) base.readers(e.pos, e.t, e.id, this::look);
    }
    private void look(Ev e) { push(e, LOOK); }

    private static boolean has(List<Ev> l, Ev e) { for (int i = 0; i < l.size(); i++) if (l.get(i).same(e)) return true; return false; }
    private static boolean has(Ev[] l, Ev e) { for (Ev x : l) if (x.same(e)) return true; return false; }

    /** 달라진 칸의 수와 칸 */
    public int changed() { return count; }
    public int changedAt(int i) { return list[i]; }
    /** 고친 세계에서 이 칸의 값 */
    public long tile(int pos, int until) { return now[pos] != SAME ? now[pos] : base.tileAfter(pos, until); }
}
