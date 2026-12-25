package dev.rewind.find;

import dev.rewind.node.Meta;
import dev.rewind.region.*;
import dev.rewind.world.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class FindTest {
    static final int DAY = Rules.DAY, T = 12 * DAY;
    final Rules rules = new Rules(new Terrain(3, 128));

    Region world(int until) {
        Region w = new Region(rules, 0, 128, null);
        w.restore(Region.genesis(rules, 0, 128));
        w.run(until, Integer.MAX_VALUE);
        return w;
    }

    @Test void 미리_돌려_본_세계는_처음부터_돌린_세계와_같다() {
        Region w = world(T);
        long before = w.digest(T);
        WhatIf f = new WhatIf(w, rules);
        Random rnd = new Random(1);
        for (int k = 0; k < 60; k++) {
            List<Ev> cmd = List.of(Rules.commandEvent(1 + rnd.nextInt(T - 1), 7, 0, rnd.nextInt(128 * 128), rnd.nextInt(5), rnd.nextLong()));
            assertTrue(f.run(cmd, T, Integer.MAX_VALUE));
            Reference r = new Reference(rules);
            r.add(cmd);
            r.run(T);
            for (int p = 0; p < r.tiles.length; p++) assertEquals(r.tiles[p], f.tile(p, T), cmd + " 칸 " + p);
        }
        assertEquals(before, w.digest(T), "이력은 읽기만 해야 한다");
    }

    @Test void 찾은_답은_다른_번호로_기록돼도_그대로_이루어진다() {
        Region w = world(T);
        List<Ev> earlier = new ArrayList<>(); // 다른 방문자가 먼저 고쳐 둔 과거
        Random rnd = new Random(2);
        while (earlier.size() < 12) { // 나무나 집을 쳐야 세계가 달라진다. 빈 땅이나 물에 하면 아무 일도 없다
            int t = 1 + rnd.nextInt(T - 1), p = rnd.nextInt(128 * 128), k = Tile.kind(w.tileAfter(p, t - 1));
            if (k == Tile.TREE || k == Tile.HOUSE) earlier.add(Rules.commandEvent(t, 100 + earlier.size(), 0, p, Rules.STRIKE, rnd.nextLong()));
        }
        long untouched = w.digest(T);
        for (Ev e : earlier) w.arrive(new Ev(e.t, e.id, e.pos, e.type, e.st, e.st2, e.fromT, e.fromPos), -2);
        w.run(T, Integer.MAX_VALUE);
        assertNotEquals(untouched, w.digest(T));
        Finder f = new Finder(w, rules, T, 0);
        // 넓게 퍼지는 후보는 하루 저장본에서 다시 돌린다. 저장본마다 끝까지 돌리면 먼저 고쳐 둔 과거까지 똑같이 나와야 한다
        for (Reference d : f.days.values()) assertEquals(w.digest(T), d.copy().run(T).digest());
        int found = 0, wide = 0;
        for (int site : rules.map.sites) if (Tile.kind(w.tileAfter(site, T)) == Tile.CENTER) for (int kind : new int[]{Wish.PEOPLE, Wish.TREES}) {
            Wish wish = new Wish(kind, site);
            Finder.Search s = f.new Search(wish, Finder.Pick.BACKWARD, Finder.Way.NARROW_FIRST);
            s.work(site, Long.MAX_VALUE, 150);
            wide += s.switched;
            for (Finder.Found a : s.best()) {
                Reference r = new Reference(rules);
                r.add(earlier);
                r.add(List.of(Rules.commandEvent(a.tick(), 1000 + found, 0, a.pos(), a.op(), a.luck())));
                r.run(T);
                assertEquals(a.score(), wish.score(rules, p -> r.tiles[p]));
                int changed = 0;
                for (int p = 0; p < r.tiles.length; p++) if (r.tiles[p] != w.tileAfter(p, T)) changed++;
                assertEquals(a.changed(), changed, a.toString());
                assertTrue(a.score() > s.before && wish.mayTouch(128, a.pos()) && a.tick() <= T - DAY);
                found++;
            }
        }
        assertTrue(found > 0 && wide > 0);
    }

    @Test void 따로_가진_세계는_수정과_취소와_굳히기를_따라간다() {
        Desk d = new Desk(rules, () -> null);
        Random rnd = new Random(5);
        TreeMap<Long, Meta.Edit> live = new TreeMap<>(), old = new TreeMap<>();
        int now = 5 * DAY, discard = 0;
        for (long i = 1; i <= 40; i++) {
            now += rnd.nextInt(60);
            if (i % 3 != 0 || live.isEmpty()) live.put(i, new Meta.Edit(i, i, rnd.nextLong(), discard + 1 + rnd.nextInt(now - discard), new int[]{rnd.nextInt(128 * 128), rnd.nextInt(5)}));
            else live.remove(live.firstKey());
            if (i % 8 == 0) {
                int h = discard += DAY / 2;
                live.values().removeIf(e -> { if (e.tick() <= h) old.put(e.index(), e); return e.tick() <= h; });
            }
            if (i % 2 == 0) continue; // 여러 수정이 한꺼번에 쌓인 때도 있다
            Reference past = new Reference(rules), all = new Reference(rules);
            for (Meta.Edit e : old.values()) { past.add(Meta.eventsOf(e)); all.add(Meta.eventsOf(e)); }
            for (Meta.Edit e : live.values()) all.add(Meta.eventsOf(e));
            past.run(discard);
            d.follow(new Desk.Moment(now, i, discard, discard, live.values(), old.values(), past));
            assertEquals(all.run(now).digest(), d.world.digest(now), "기록 " + i);
        }
    }
}
