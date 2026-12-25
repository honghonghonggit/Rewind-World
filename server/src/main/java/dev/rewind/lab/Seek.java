package dev.rewind.lab;

import dev.rewind.find.*;
import dev.rewind.find.Finder.*;
import dev.rewind.region.Region;
import dev.rewind.world.*;

import java.nio.file.*;
import java.util.*;

/**
 * 비교 실험: 바라는 지금을 만드는 과거를 정해진 시간 안에 찾는가. 네 방식 모두 같은 세계, 같은 소원, 같은 시간, 스레드 하나다.
 *   plain   아무 데나 고르고, 후보마다 그날 저장본부터 전부 다시 돌림
 *   follow  아무 데나 고르고, 영향받은 사건만 따라감
 *   back    거꾸로 거슬러 올라가 고르고, 영향받은 사건만 따라감
 *   ours    back에 "넓게 퍼지는 후보는 미뤘다가 전부 돌리기"와 "집이 그대로 지어지면 바로 버리기"를 더함
 * 사용: Seek 세계크기 시드 소원종류마다수 초 출력파일(붙여 씀)
 */
public final class Seek {
    public static void main(String[] a) throws Exception {
        int size = Integer.parseInt(a[0]), per = Integer.parseInt(a[2]), T = 26 * Rules.DAY;
        long seed = Long.parseLong(a[1]);
        double secs = Double.parseDouble(a[3]);
        Rules rules = new Rules(new Terrain(seed, size));
        Region w = new Region(rules, 0, size, null);
        w.restore(Region.genesis(rules, 0, size));
        w.run(T, Integer.MAX_VALUE);
        Finder f = new Finder(w, rules, T, T - 20 * Rules.DAY);
        Random rnd = new Random(seed);
        String[] names = {"plain", "follow", "back", "ours"};
        Pick[] picks = {Pick.ANYWHERE, Pick.ANYWHERE, Pick.BACKWARD, Pick.BACKWARD};
        Way[] ways = {Way.REPLAY_ALL, Way.FOLLOW, Way.FOLLOW, Way.NARROW_FIRST};
        List<String> rows = new ArrayList<>();
        for (int k = -1; k < per; k++) for (int kind = 0; kind < 4; kind++) { // 첫 번은 기계어로 바뀔 시간을 준다
            Wish wish = pickWish(rules, w, T, rnd, kind);
            for (int m = 0; m < 4; m++) {
                Finder.Search s = f.new Search(wish, picks[m], ways[m]);
                long t0 = System.nanoTime();
                s.work(k, t0 + (long) ((k < 0 ? 1 : secs) * 1e9), Integer.MAX_VALUE);
                Found b = s.best().isEmpty() ? null : s.best().getFirst();
                if (b != null) check(rules, f, wish, b, T);
                if (k >= 0) rows.add(String.join(",", "" + size, "" + seed, "" + kind, "" + k, names[m], "" + s.count, "" + s.switched, s.firstAt < 0 ? "" : "" + (s.firstAt - t0) / 1_000_000, "" + s.before, b == null ? "" : "" + b.score(), b == null ? "" : "" + b.changed()));
            }
        }
        Path out = Path.of(a[4]);
        if (!Files.exists(out)) rows.addFirst("world,seed,wish,n,method,tried,switched,first_ms,before,best,changed");
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.write(out, rows, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** 찾았다는 답을 처음부터 따로 돌린 정답으로 확인한다. */
    private static void check(Rules rules, Finder f, Wish wish, Found b, int T) {
        Reference r = new Reference(rules);
        r.add(List.of(Rules.commandEvent(b.tick(), 9, 0, b.pos(), b.op(), b.luck())));
        r.run(T);
        int n = 0;
        for (int p = 0; p < r.tiles.length; p++) if (r.tiles[p] != f.base.tileAfter(p, T)) n++;
        if (wish.score(rules, p -> r.tiles[p]) != b.score() || n != b.changed()) throw new IllegalStateException("찾은 답이 정답과 다름: " + b);
    }

    private static Wish pickWish(Rules rules, Region w, int T, Random rnd, int kind) {
        while (true) {
            int p = kind >= Wish.PEOPLE ? rules.map.sites[rnd.nextInt(rules.map.sites.length)] : rnd.nextInt(rules.map.size * rules.map.size), k = Tile.kind(w.tileAfter(p, T));
            Wish wish = new Wish(kind, p);
            if (kind >= Wish.PEOPLE ? k == Tile.CENTER : kind == Wish.NO_HOUSE ? k == Tile.HOUSE : near(rules, p) && k == Tile.EMPTY && rules.map.grass(p) && !rules.map.reserved(p) && wish.score(rules, q -> w.tileAfter(q, T)) == 0) return wish;
        }
    }
    /** 집은 마을 둘레에만 생기므로 그 안의 빈 자리만 고른다. */
    private static boolean near(Rules rules, int p) { for (int s : rules.map.sites) if (rules.map.dist(s, p) <= 8) return true; return false; }
}
