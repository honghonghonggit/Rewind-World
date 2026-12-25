package dev.rewind;

import dev.rewind.lab.Mesh;
import dev.rewind.region.Region;
import dev.rewind.world.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 서버 없이 엔진만: 과거를 고친 결과가 처음부터 다시 돌린 결과와 같은가 */
class EngineTest {
    private static final int SIZE = 128, REGION = 32, T = 1600;

    private static Ev anywhere(Random rnd, Rules rules, int index) {
        int op = rnd.nextInt(5), pos = op == Rules.GIFT ? rules.map.sites[rnd.nextInt(rules.map.sites.length)] : rnd.nextInt(SIZE * SIZE);
        return Rules.commandEvent(1 + rnd.nextInt(T - 1), index, 0, pos, op, index);
    }
    private static Ev copy(Ev e) { return new Ev(e.t, e.id, e.pos, e.type, e.st, e.st2, e.fromT, e.fromPos); }

    @ParameterizedTest @ValueSource(longs = {1, 2, 3, 4})
    void 아무때나_고치고_되돌려도_처음부터_돌린_것과_같다(long seed) {
        Rules rules = new Rules(new Terrain(seed, SIZE));
        Mesh m = new Mesh(rules, REGION);
        m.run(T, 48);
        Random rnd = new Random(seed);
        List<Ev> live = new ArrayList<>();
        for (int k = 1; k <= 25; k++) {
            if (k % 4 == 0) m.cancel(live.remove(rnd.nextInt(live.size())));
            else { Ev e = anywhere(rnd, rules, k); live.add(e); m.command(copy(e)); }
            // 다 끝나기 전에 다음 수정이 오는 경우도 섞는다
            if (k % 3 == 0) for (Region r : m.regions) r.run(T, 50);
            else {
                m.run(T, 48);
                Reference r = new Reference(rules);
                for (Ev e : live) r.add(List.of(copy(e)));
                assertEquals(r.run(T).digest(), m.digest(T), "수정 " + k);
            }
        }
    }

    @Test void 규칙은_약속한_거리와_시간을_지킨다() {
        Rules rules = new Rules(new Terrain(3, SIZE));
        Reference r = new Reference(rules);
        int[] checked = {0};
        Rules.Out out = new Rules.Out();
        for (int t = 1; t <= T; t++) {
            for (Ev e : new ArrayList<>(r.queue)) if (e.t == t) {
                rules.run(e, (dx, dy) -> {
                    assertTrue(Math.abs(dx) <= Rules.SIGHT && Math.abs(dy) <= Rules.SIGHT);
                    int x = e.pos % SIZE + dx, y = e.pos / SIZE + dy;
                    return x < 0 || y < 0 || x >= SIZE || y >= SIZE ? Tile.ROCK : r.tiles[y * SIZE + x];
                }, out);
                for (Ev o : out.evs) { assertTrue(o.t > e.t); assertTrue(rules.map.dist(o.pos, e.pos) <= Rules.JUMP); }
                checked[0]++;
            }
            r.run(t);
        }
        assertTrue(checked[0] > 5000);
    }

    @Test void 저장한_그림에서_이어도_같은_세계다() {
        Rules rules = new Rules(new Terrain(5, SIZE));
        Mesh m = new Mesh(rules, REGION);
        m.run(T, 48);
        Mesh n = new Mesh(rules, REGION, m.images(700));
        n.run(T, 48);
        assertEquals(m.digest(T), n.digest(T));
        // 굳힌 뒤에도 남은 과거는 고칠 수 있다
        for (Region r : m.regions) r.fold(700);
        Ev e = Rules.commandEvent(900, 1, 0, rules.map.sites[0] + 5, Rules.STRIKE, 1);
        m.command(copy(e)); n.command(copy(e));
        m.run(T, 48); n.run(T, 48);
        Reference r = new Reference(rules);
        r.add(List.of(copy(e)));
        assertEquals(r.run(T).digest(), m.digest(T));
        assertEquals(r.digest(), n.digest(T));
    }
}
